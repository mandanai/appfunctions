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
}
