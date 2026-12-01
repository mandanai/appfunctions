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
import com.example.appfunctions.agent.llm.core.ToolOutcome
import com.example.appfunctions.agent.llm.core.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextBudgetTest {
    private fun user(text: String) = ConversationItem.UserMessage(text)

    private fun answer(text: String) = ConversationItem.AssistantTurn(listOf(AssistantPart.Text(text)))

    private val call = AssistantPart.ToolCall("c1", "tool", "{}", "pkg", "pkg#tool")

    private fun exchange(
        question: String,
        reply: String,
    ) = listOf(user(question), answer(reply))

    @Test
    fun `a request within the limit is sent whole`() {
        val conversation = exchange("a".repeat(10), "b".repeat(10))

        val fit = ContextBudget.fit(conversation, fixedChars = 5, maxChars = 100) as ContextBudget.Fit.Fits

        assertEquals(conversation, fit.conversation)
        assertFalse(fit.omitted)
    }

    @Test
    fun `the oldest exchanges are left out first and the newest is kept`() {
        val old = exchange("a".repeat(40), "b".repeat(40))
        val middle = exchange("c".repeat(40), "d".repeat(40))
        val current = listOf(user("e".repeat(40)))

        val fit = ContextBudget.fit(old + middle + current, fixedChars = 0, maxChars = 130) as ContextBudget.Fit.Fits

        assertEquals(middle + current, fit.conversation)
        assertTrue(fit.omitted)
    }

    @Test
    fun `a tool call is never separated from its result`() {
        val withTools =
            listOf(
                user("x".repeat(50)),
                ConversationItem.AssistantTurn(listOf(call)),
                ConversationItem.ToolResults(listOf(ToolResult("c1", "tool", "pkg#tool", "y".repeat(50)))),
                answer("done"),
            )
        val current = listOf(user("z"))

        val fit = ContextBudget.fit(withTools + current, fixedChars = 0, maxChars = 20) as ContextBudget.Fit.Fits

        assertEquals(current, fit.conversation)
    }

    @Test
    fun `the fixed part of the request counts against the limit`() {
        val conversation = exchange("a".repeat(10), "b".repeat(10)) + listOf(user("c".repeat(10)))

        val fit = ContextBudget.fit(conversation, fixedChars = 25, maxChars = 50) as ContextBudget.Fit.Fits

        assertEquals(listOf(user("c".repeat(10))), fit.conversation)
    }

    @Test
    fun `the current exchange is never cut even when it alone is too large`() {
        val current =
            listOf(
                user("a".repeat(40)),
                ConversationItem.AssistantTurn(listOf(call)),
                ConversationItem.ToolResults(listOf(ToolResult("c1", "tool", "pkg#tool", "b".repeat(200)))),
            )

        val fit = ContextBudget.fit(exchange("old", "old") + current, fixedChars = 0, maxChars = 100)

        assertTrue(fit is ContextBudget.Fit.TooLarge)
    }

    private fun toolRound(
        id: String,
        result: String,
        status: ToolOutcome = ToolOutcome.SUCCEEDED,
    ) = listOf(
        ConversationItem.AssistantTurn(listOf(AssistantPart.ToolCall(id, "tool", "{}", "pkg", "pkg#tool"))),
        ConversationItem.ToolResults(listOf(ToolResult(id, "tool", "pkg#tool", result, status = status))),
    )

    @Test
    fun `non-latin text weighs more than latin text`() {
        assertEquals(10, ContextBudget.weightedLength("a".repeat(10)))
        assertEquals(30, ContextBudget.weightedLength("สวัสดีครับครับ".take(10)))
        assertEquals(3 + 3, ContextBudget.weightedLength("你好"))
        assertEquals(1 + 3, ContextBudget.weightedLength("a\uD83D\uDE00"))
    }

    @Test
    fun `thai history is cut sooner than latin history of the same length`() {
        val thai = exchange("ก".repeat(40), "ข".repeat(40))
        val latin = exchange("a".repeat(40), "b".repeat(40))
        val current = listOf(user("z"))

        val thaiFit = ContextBudget.fit(thai + current, fixedChars = 0, maxChars = 100) as ContextBudget.Fit.Fits
        val latinFit = ContextBudget.fit(latin + current, fixedChars = 0, maxChars = 100) as ContextBudget.Fit.Fits

        assertEquals(current, thaiFit.conversation)
        assertEquals(latin + current, latinFit.conversation)
    }

    @Test
    fun `earlier results of the current exchange are shortened oldest first and every call stays answered`() {
        val current =
            listOf(user("go")) + toolRound("c1", "x".repeat(500)) + toolRound("c2", "y".repeat(500)) + toolRound("c3", "z".repeat(50))

        val fit = ContextBudget.fit(current, fixedChars = 0, maxChars = 700) as ContextBudget.Fit.Fits

        val results = fit.conversation.filterIsInstance<ConversationItem.ToolResults>().map { it.results.single() }
        assertTrue(fit.omitted)
        assertTrue(results[0].result.startsWith("This call ran (status: succeeded)"))
        assertEquals("y".repeat(500), results[1].result)
        assertEquals("z".repeat(50), results[2].result)
        assertEquals(listOf("c1", "c2", "c3"), results.map { it.callId })
        assertEquals(current.size, fit.conversation.size)
    }

    @Test
    fun `a shortened result still says how the call ended`() {
        val current = listOf(user("go")) + toolRound("c1", "x".repeat(500), ToolOutcome.FAILED) + toolRound("c2", "ok")

        val fit = ContextBudget.fit(current, fixedChars = 0, maxChars = 300) as ContextBudget.Fit.Fits

        val first = fit.conversation.filterIsInstance<ConversationItem.ToolResults>().first().results.single()
        assertEquals(ToolOutcome.FAILED, first.status)
        assertTrue(first.result.contains("status: failed"))
        assertTrue(first.result.contains("500-character"))
    }

    @Test
    fun `the last round is never shortened so it is too large when it alone does not fit`() {
        val current = listOf(user("go")) + toolRound("c1", "x".repeat(500)) + toolRound("c2", "y".repeat(500))

        val fit = ContextBudget.fit(current, fixedChars = 0, maxChars = 400)

        assertTrue(fit is ContextBudget.Fit.TooLarge)
    }

    @Test
    fun `shortening changes the copy and not the transcript it was given`() {
        val current = listOf(user("go")) + toolRound("c1", "x".repeat(500)) + toolRound("c2", "ok")
        val before = current.toList()

        ContextBudget.fit(current, fixedChars = 0, maxChars = 300)

        assertEquals(before, current)
        assertEquals("x".repeat(500), (current[2] as ConversationItem.ToolResults).results.single().result)
    }

    @Test
    fun `an empty conversation that the fixed part overfills is too large`() {
        assertTrue(ContextBudget.fit(emptyList(), fixedChars = 50, maxChars = 10) is ContextBudget.Fit.TooLarge)
    }
}
