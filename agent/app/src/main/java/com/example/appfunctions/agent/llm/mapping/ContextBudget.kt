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

/**
 * Keeps a stateless request within a size limit by leaving out the oldest whole exchanges. Sizes are
 * [weightedLength]s, an estimate of tokens times [NON_ASCII_WEIGHT] rather than a count of characters.
 */
object ContextBudget {
    /** Thai, CJK and similar text costs about one token a character, where Latin text costs a quarter of that. */
    const val NON_ASCII_WEIGHT = 3

    sealed interface Fit {
        /** [conversation] is what to send; [omitted] says whether anything older was left out or shortened. */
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

    /** The size of [text] in budget units: one for an ASCII character and [NON_ASCII_WEIGHT] for any other. */
    fun weightedLength(text: String): Int {
        var total = 0L
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            total += if (codePoint < ASCII_LIMIT) 1 else NON_ASCII_WEIGHT
            index += Character.charCount(codePoint)
        }
        return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * An exchange is one user message and everything that followed it up to the next, so a tool call is never
     * separated from its result. The current exchange is never cut: dropping the calls the agent already made
     * could make it repeat them. When it alone is too large, the results of its earlier rounds are shortened
     * instead, oldest first, to a note that the call ran and how it ended. [fixedChars] is what the request
     * carries besides the conversation. Only the returned copy changes; the caller's transcript is untouched.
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
        if (total > maxChars) {
            val current = exchanges.lastOrNull() ?: return Fit.TooLarge(total, maxChars)
            val shortened = shortenEarlierResults(current, total - maxChars) ?: return Fit.TooLarge(total, maxChars)
            return Fit.Fits(shortened, omitted = true)
        }
        return Fit.Fits(exchanges.drop(keepFrom).flatten(), omitted = true)
    }

    /** The exchange with enough earlier-round results replaced to save [excess], or null if that isn't enough. The last round stays whole. */
    private fun shortenEarlierResults(
        exchange: List<ConversationItem>,
        excess: Int,
    ): List<ConversationItem>? {
        val earlierRounds = exchange.indices.filter { exchange[it] is ConversationItem.ToolResults }.dropLast(1)
        var remaining = excess
        val shortened = exchange.toMutableList()
        for (position in earlierRounds) {
            if (remaining <= 0) break
            val round = shortened[position] as ConversationItem.ToolResults
            shortened[position] =
                ConversationItem.ToolResults(
                    round.results.map { result ->
                        if (remaining <= 0) return@map result
                        val note = resultNote(result)
                        val saved = weightedLength(result.result) - weightedLength(note)
                        if (saved <= 0) {
                            result
                        } else {
                            remaining -= saved
                            result.copy(result = note)
                        }
                    },
                )
        }
        return shortened.takeIf { remaining <= 0 }
    }

    private fun resultNote(result: ToolResult): String =
        "This call ran (status: ${result.status.name.lowercase()}); its ${result.result.length}-character result was left out to fit the context limit."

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
            is ConversationItem.UserMessage -> weightedLength(item.text)
            is ConversationItem.AssistantTurn ->
                item.parts.sumOf {
                    when (it) {
                        is AssistantPart.Text -> weightedLength(it.text)
                        is AssistantPart.Reasoning -> weightedLength(it.text)
                        is AssistantPart.ToolCall -> weightedLength(it.wireName) + weightedLength(it.rawArguments)
                    }
                }
            is ConversationItem.ToolResults -> item.results.sumOf { weightedLength(it.result) + weightedLength(it.wireName) }
        }

    private const val ASCII_LIMIT = 128
}
