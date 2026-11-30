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
package com.example.appfunctions.agent.llm.mapping

import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.ConversationItem.AssistantTurn
import com.example.appfunctions.agent.llm.core.ConversationItem.ToolResults
import com.example.appfunctions.agent.llm.core.ConversationItem.UserMessage
import com.example.appfunctions.agent.llm.core.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptSanitizerTest {
    private fun call(id: String) = AssistantPart.ToolCall(id, "wire_$id", "{}", "pkg", "fn_$id")

    private fun result(
        id: String,
        text: String = "ok",
    ) = ToolResult(id, "wire_$id", "fn_$id", text)

    @Test
    fun `a complete transcript is unchanged`() {
        val items =
            listOf(
                UserMessage("hi"),
                AssistantTurn(listOf(call("1"))),
                ToolResults(listOf(result("1"))),
                AssistantTurn(listOf(AssistantPart.Text("done"))),
            )

        assertEquals(items, TranscriptSanitizer.answerDanglingToolCalls(items))
    }

    @Test
    fun `a call interrupted before any result gets a synthetic result`() {
        val items = listOf(UserMessage("hi"), AssistantTurn(listOf(call("1"), call("2"))), UserMessage("never mind"))

        val sanitized = TranscriptSanitizer.answerDanglingToolCalls(items)

        val results = (sanitized[2] as ToolResults).results
        assertEquals(listOf("1", "2"), results.map { it.callId })
        assertEquals(TranscriptSanitizer.UNANSWERED_CALL_RESULT, results[0].result)
        assertEquals(UserMessage("never mind"), sanitized[3])
    }

    @Test
    fun `only the unanswered calls of a turn are filled in`() {
        val items = listOf(AssistantTurn(listOf(call("1"), call("2"))), ToolResults(listOf(result("2", "real"))))

        val results = (TranscriptSanitizer.answerDanglingToolCalls(items)[1] as ToolResults).results

        assertEquals(listOf("1", "2"), results.map { it.callId })
        assertEquals(TranscriptSanitizer.UNANSWERED_CALL_RESULT, results[0].result)
        assertEquals("real", results[1].result)
    }

    @Test
    fun `a call at the very end is answered too`() {
        val sanitized = TranscriptSanitizer.answerDanglingToolCalls(listOf(AssistantTurn(listOf(call("1")))))

        assertEquals(2, sanitized.size)
        assertEquals("1", (sanitized[1] as ToolResults).results.single().callId)
    }

    @Test
    fun `a result that answers no call of the preceding turn is dropped`() {
        val items: List<ConversationItem> =
            listOf(
                UserMessage("hi"),
                ToolResults(listOf(result("ghost"))),
                AssistantTurn(listOf(call("1"))),
                ToolResults(listOf(result("1"), result("ghost"))),
            )

        val sanitized = TranscriptSanitizer.answerDanglingToolCalls(items)

        assertEquals(listOf(UserMessage("hi"), items[2], ToolResults(listOf(result("1")))), sanitized)
    }

    @Test
    fun `a call with an unresolved function is answered under its wire name`() {
        val unresolved = AssistantPart.ToolCall("1", "mystery", "{}")

        val synthetic =
            (
                TranscriptSanitizer.answerDanglingToolCalls(
                    listOf(AssistantTurn(listOf(unresolved))),
                )[1] as ToolResults
            ).results.single()

        assertEquals("mystery", synthetic.functionId)
    }
}
