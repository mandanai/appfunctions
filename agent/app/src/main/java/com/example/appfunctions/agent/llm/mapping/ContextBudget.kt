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

/** Keeps a stateless request within a size limit by leaving out the oldest whole exchanges. */
object ContextBudget {
    sealed interface Fit {
        /** [conversation] is what to send; [omitted] says whether anything older was left out. */
        data class Fits(
            val conversation: List<ConversationItem>,
            val omitted: Boolean,
        ) : Fit

        /** The system prompt, tools and the current exchange alone are over the limit. */
        data class TooLarge(
            val neededChars: Int,
            val maxChars: Int,
        ) : Fit
    }

    /**
     * An exchange is one user message and everything that followed it up to the next, so a tool call is never
     * separated from its result. The current exchange is never cut: dropping the calls the agent already made
     * could make it repeat them. [fixedChars] is what the request carries besides the conversation.
     */
    fun fit(
        conversation: List<ConversationItem>,
        fixedChars: Int,
        maxChars: Int,
    ): Fit {
        val exchanges = exchanges(conversation)
        var total = fixedChars + exchanges.sumOf { size(it) }
        if (total <= maxChars) return Fit.Fits(conversation, omitted = false)
        var keepFrom = 0
        while (total > maxChars && keepFrom < exchanges.lastIndex) {
            total -= size(exchanges[keepFrom])
            keepFrom++
        }
        if (total > maxChars) return Fit.TooLarge(total, maxChars)
        return Fit.Fits(exchanges.drop(keepFrom).flatten(), omitted = true)
    }

    private fun exchanges(conversation: List<ConversationItem>): List<List<ConversationItem>> =
        buildList {
            var current = mutableListOf<ConversationItem>()
            for (item in conversation) {
                if (item is ConversationItem.UserMessage && current.isNotEmpty()) {
                    add(current)
                    current = mutableListOf()
                }
                current += item
            }
            if (current.isNotEmpty()) add(current)
        }

    private fun size(exchange: List<ConversationItem>): Int = exchange.sumOf(::size)

    private fun size(item: ConversationItem): Int =
        when (item) {
            is ConversationItem.UserMessage -> item.text.length
            is ConversationItem.AssistantTurn ->
                item.parts.sumOf {
                    when (it) {
                        is AssistantPart.Text -> it.text.length
                        is AssistantPart.Reasoning -> it.text.length
                        is AssistantPart.ToolCall -> it.wireName.length + it.rawArguments.length
                    }
                }
            is ConversationItem.ToolResults -> item.results.sumOf { it.result.length + it.wireName.length }
        }
}
