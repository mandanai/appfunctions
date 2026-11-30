/*
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.example.appfunctions.agent.domain.chat

import com.example.appfunctions.agent.data.ChatRepository
import com.example.appfunctions.agent.data.FakeConversationRepository
import com.example.appfunctions.agent.data.FakeToolExecutionJournal
import com.example.appfunctions.agent.data.LlmModel
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.db.entities.MessageEntity
import com.example.appfunctions.agent.data.db.entities.MessageProcessingStatus
import com.example.appfunctions.agent.data.db.entities.MessageRole
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.domain.execution.ToolFailureReason
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.ToolOutcome
import com.example.appfunctions.agent.llm.core.ToolResult
import com.example.appfunctions.agent.llm.gemini.GEMINI_INTERACTION_ID_KEY
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManageConversationUseCaseTest {
    private val chatRepository: ChatRepository = mockk()
    private val conversations = FakeConversationRepository()
    private val journal = FakeToolExecutionJournal()
    private val useCase = ManageConversationUseCase(conversations, chatRepository, journal)

    private fun thread(latestInteractionId: String?) =
        ThreadEntity("t1", 0L, LlmModel(LlmProviderName.GEMINI, "gemini-2.5-flash"), latestInteractionId)

    private fun message(
        role: MessageRole,
        text: String,
        status: MessageProcessingStatus,
    ) = MessageEntity("m-$text", "t1", role, text, 0L, status)

    @Test
    fun `an existing transcript is returned as it is`() =
        runTest {
            conversations.append("t1", listOf(ConversationItem.UserMessage("hi")))

            assertEquals(listOf(ConversationItem.UserMessage("hi")), useCase.load(thread("old")))
        }

    @Test
    fun `a thread without history and without an interaction starts empty`() =
        runTest {
            assertEquals(emptyList<ConversationItem>(), useCase.load(thread(null)))
        }

    @Test
    fun `a legacy thread is seeded from its processed messages and anchored on its interaction`() =
        runTest {
            every { chatRepository.getMessagesForThread("t1") } returns
                flowOf(
                    listOf(
                        message(MessageRole.USER, "q1", MessageProcessingStatus.PROCESSED),
                        message(MessageRole.ASSISTANT, "a1", MessageProcessingStatus.PROCESSED),
                        message(MessageRole.ASSISTANT, "boom", MessageProcessingStatus.FAILED),
                        message(MessageRole.USER, "pending", MessageProcessingStatus.PENDING_AGENT_RESPONSE),
                    ),
                )

            val seeded = useCase.load(thread("interaction_7"))

            assertEquals(ConversationItem.UserMessage("q1"), seeded[0])
            assertEquals(listOf(AssistantPart.Text("a1")), (seeded[1] as ConversationItem.AssistantTurn).parts)
            val anchor = seeded[2] as ConversationItem.AssistantTurn
            assertEquals(emptyList<AssistantPart>(), anchor.parts)
            assertEquals("interaction_7", anchor.origin!!.raw[GEMINI_INTERACTION_ID_KEY]!!.jsonPrimitive.content)
            assertEquals(3, seeded.size)
        }

    @Test
    fun `the seed is saved once so later loads return it unchanged`() =
        runTest {
            every { chatRepository.getMessagesForThread("t1") } returns flowOf(emptyList())

            val first = useCase.load(thread("interaction_7"))
            val second = useCase.load(thread("interaction_7"))

            assertEquals(first, second)
            assertEquals(1, conversations.getItems("t1").size)
        }

    private fun interruptedTurn() =
        ConversationItem.AssistantTurn(
            listOf(
                AssistantPart.ToolCall("started", "send", "{}", "pkg", "pkg#send"),
                AssistantPart.ToolCall("never", "create", "{}", "pkg", "pkg#create"),
            ),
        )

    @Test
    fun `a turn cut off mid-call gets one result per call, uncertain for the started call and not executed for the rest`() =
        runTest {
            conversations.append("t1", listOf(ConversationItem.UserMessage("go"), interruptedTurn()))
            journal.markStarted("t1", "started", ToolRef("pkg", "pkg#send"), "hash")

            val loaded = useCase.load(thread(null))

            val results = (loaded.last() as ConversationItem.ToolResults).results
            assertEquals(listOf("started", "never"), results.map { it.callId })
            assertEquals(listOf(ToolOutcome.UNCERTAIN, ToolOutcome.NOT_EXECUTED), results.map { it.status })
            assertEquals(ToolFailureReason.INTERRUPTED, results[0].reason)
            assertTrue(results[0].result.contains("do_not_retry_without_user_confirmation"))
            assertEquals(emptySet<String>(), journal.unfinishedCallIds("t1"))
        }

    @Test
    fun `the answers to a cut-off turn are saved once and nothing is run again`() =
        runTest {
            conversations.append("t1", listOf(ConversationItem.UserMessage("go"), interruptedTurn()))

            val first = useCase.load(thread(null))
            val second = useCase.load(thread(null))

            assertEquals(first, second)
            assertEquals(3, conversations.getItems("t1").size)
            assertEquals(emptyList<String>(), journal.startedCallIds)
        }

    @Test
    fun `a turn whose calls were answered is left alone`() =
        runTest {
            val answered = ConversationItem.ToolResults(listOf(ToolResult("started", "send", "pkg#send", "{}")))
            val turn = ConversationItem.AssistantTurn(listOf(AssistantPart.ToolCall("started", "send", "{}", "pkg", "pkg#send")))
            conversations.append("t1", listOf(ConversationItem.UserMessage("go"), turn, answered))

            assertEquals(3, useCase.load(thread(null)).size)
            assertEquals(3, conversations.getItems("t1").size)
        }
}
