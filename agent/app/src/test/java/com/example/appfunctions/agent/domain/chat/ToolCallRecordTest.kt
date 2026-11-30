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

import com.example.appfunctions.agent.data.TimedConversationItem
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.ToolOutcome
import com.example.appfunctions.agent.llm.core.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToolCallRecordTest {
    private fun call(
        id: String,
        wireName: String = "chat_send",
        functionId: String? = "AppFunctions#send",
        arguments: String = "{\"text\":\"hi\"}",
    ) = AssistantPart.ToolCall(id, wireName, arguments, "com.example.chat", functionId)

    private fun turn(
        at: Long,
        vararg calls: AssistantPart.ToolCall,
    ) = TimedConversationItem(at, ConversationItem.AssistantTurn(listOf<AssistantPart>(AssistantPart.Text("ok")) + calls))

    private fun results(
        at: Long,
        vararg results: ToolResult,
    ) = TimedConversationItem(at, ConversationItem.ToolResults(results.toList()))

    private fun result(
        id: String,
        status: ToolOutcome = ToolOutcome.SUCCEEDED,
        duration: Long? = null,
        text: String = "{\"ok\":true}",
        reason: String? = null,
    ) = ToolResult(id, "chat_send", "AppFunctions#send", text, status = status, reason = reason, durationMillis = duration)

    @Test
    fun aCallIsPairedWithItsResultByCallId() {
        val records =
            listOf(
                TimedConversationItem(1, ConversationItem.UserMessage("send hi")),
                turn(10, call("c1")),
                results(20, result("c1", duration = 340, text = "sent")),
            ).toToolCallRecords()

        val record = records.single()
        assertEquals("c1", record.callId)
        assertEquals(ToolCallState.SUCCEEDED, record.state)
        assertEquals(340L, record.durationMillis)
        assertEquals("sent", record.result)
        assertEquals("{\"text\":\"hi\"}", record.arguments)
        assertEquals(10L, record.requestedAt)
        assertEquals("com.example.chat", record.packageName)
    }

    @Test
    fun aCallWithoutAResultIsPending() {
        val records = listOf(turn(10, call("c1"), call("c2")), results(20, result("c1"))).toToolCallRecords()

        assertEquals(listOf(ToolCallState.SUCCEEDED, ToolCallState.PENDING), records.map { it.state })
        assertNull(records[1].result)
        assertNull(records[1].durationMillis)
    }

    @Test
    fun everyKindOfOutcomeHasItsOwnState() {
        val outcomes = ToolOutcome.entries
        val calls = outcomes.mapIndexed { index, _ -> call("c$index") }
        val resultItems = outcomes.mapIndexed { index, outcome -> result("c$index", outcome) }

        val states = listOf(turn(1, *calls.toTypedArray()), results(2, *resultItems.toTypedArray())).toToolCallRecords().map { it.state }

        assertEquals(
            listOf(
                ToolCallState.SUCCEEDED,
                ToolCallState.FAILED,
                ToolCallState.NOT_EXECUTED,
                ToolCallState.UNCERTAIN,
                ToolCallState.REJECTED,
            ),
            states,
        )
    }

    @Test
    fun callsKeepTheOrderOfTheTurnsAndAnUnknownFunctionStillShows() {
        val records =
            listOf(
                turn(1, call("a"), call("b", wireName = "made_up", functionId = null)),
                results(2, result("a"), result("b", ToolOutcome.REJECTED, reason = "unknown_tool")),
                turn(3, call("c")),
            ).toToolCallRecords()

        assertEquals(listOf("a", "b", "c"), records.map { it.callId })
        assertNull(records[1].functionId)
        assertEquals("made_up", records[1].wireName)
        assertEquals("unknown_tool", records[1].reason)
        assertEquals(listOf(1L, 1L, 3L), records.map { it.requestedAt })
    }

    @Test
    fun aTranscriptWithoutCallsHasNoRecords() {
        assertEquals(emptyList<ToolCallRecord>(), listOf(TimedConversationItem(1, ConversationItem.UserMessage("hi"))).toToolCallRecords())
    }
}
