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
import com.example.appfunctions.agent.data.ConversationRepository
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.ToolExecutionJournal
import com.example.appfunctions.agent.data.db.entities.MessageProcessingStatus
import com.example.appfunctions.agent.data.db.entities.MessageRole
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.domain.execution.ToolFailureReason
import com.example.appfunctions.agent.domain.execution.ToolResultEnvelope
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.ProviderOrigin
import com.example.appfunctions.agent.llm.core.ToolOutcome
import com.example.appfunctions.agent.llm.core.ToolResult
import com.example.appfunctions.agent.llm.gemini.GEMINI_INTERACTION_ID_KEY
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject

/** Use case to read and extend a thread's provider-neutral transcript. */
class ManageConversationUseCase
    @Inject
    constructor(
        private val conversationRepository: ConversationRepository,
        private val chatRepository: ChatRepository,
        private val toolExecutionJournal: ToolExecutionJournal,
    ) {
        /**
         * Returns the transcript of [thread]. A thread from before transcripts existed has none, so
         * it is seeded once from its processed chat messages, ending in an anchor for the Gemini
         * interaction it already has.
         */
        suspend fun load(thread: ThreadEntity): List<ConversationItem> {
            val items = answerInterruptedCalls(thread.threadId, conversationRepository.getItems(thread.threadId))
            val interactionId = thread.latestInteractionId
            if (items.isNotEmpty() || interactionId == null) return items

            val history =
                chatRepository.getMessagesForThread(thread.threadId).first()
                    .filter { it.processingStatus == MessageProcessingStatus.PROCESSED && it.textContent.isNotBlank() }
                    .map { message ->
                        when (message.role) {
                            MessageRole.USER -> ConversationItem.UserMessage(message.textContent)
                            MessageRole.ASSISTANT ->
                                ConversationItem.AssistantTurn(listOf(AssistantPart.Text(message.textContent)))
                        }
                    }
            val anchor =
                ConversationItem.AssistantTurn(
                    parts = emptyList(),
                    origin =
                        ProviderOrigin(
                            providerType = LlmProviderName.GEMINI,
                            model = thread.llmModel.modelName,
                            raw = buildJsonObject { put(GEMINI_INTERACTION_ID_KEY, interactionId) },
                        ),
                )
            val seeded = history + anchor
            conversationRepository.append(thread.threadId, seeded)
            return seeded
        }

        /**
         * A turn that ends in an assistant message whose calls have no results was cut off, by a crash or an
         * error. The results are written now, once, so every provider sees exactly one per call: a call the
         * journal shows as started has an unknown outcome, and one it never saw did not run. Nothing is re-run.
         */
        private suspend fun answerInterruptedCalls(
            threadId: String,
            items: List<ConversationItem>,
        ): List<ConversationItem> {
            val calls = (items.lastOrNull() as? ConversationItem.AssistantTurn)?.toolCalls.orEmpty()
            if (calls.isEmpty()) return items
            val started = toolExecutionJournal.unfinishedCallIds(threadId)
            val results =
                ConversationItem.ToolResults(
                    calls.map { call ->
                        val functionId = call.functionId ?: call.wireName
                        val mayHaveRun = call.callId in started
                        val status = if (mayHaveRun) ToolOutcome.UNCERTAIN else ToolOutcome.NOT_EXECUTED
                        ToolResult(
                            callId = call.callId,
                            wireName = call.wireName,
                            functionId = functionId,
                            result =
                                ToolResultEnvelope.content(
                                    status,
                                    ToolFailureReason.INTERRUPTED,
                                    if (mayHaveRun) {
                                        "The app was interrupted while this call was running. It may or may not have taken effect."
                                    } else {
                                        "The app was interrupted before this call started, so it did not run."
                                    },
                                ),
                            status = status,
                            reason = ToolFailureReason.INTERRUPTED,
                        )
                    },
                )
            conversationRepository.append(threadId, listOf(results))
            calls.filter { it.callId in started }.forEach { toolExecutionJournal.markFinished(threadId, it.callId) }
            return items + results
        }

        suspend fun append(
            threadId: String,
            items: List<ConversationItem>,
        ) = conversationRepository.append(threadId, items)
    }
