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

import com.example.appfunctions.agent.domain.execution.ToolFailureReason
import com.example.appfunctions.agent.domain.execution.ToolResultEnvelope
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.ConversationItem.AssistantTurn
import com.example.appfunctions.agent.llm.core.ConversationItem.ToolResults
import com.example.appfunctions.agent.llm.core.ToolOutcome
import com.example.appfunctions.agent.llm.core.ToolResult

object TranscriptSanitizer {
    /** A call with no recorded result: it is not known to have run, so the model must not assume it did. */
    val UNANSWERED_CALL_RESULT =
        ToolResultEnvelope.content(
            ToolOutcome.NOT_EXECUTED,
            ToolFailureReason.INTERRUPTED,
            "The call was interrupted before it produced a result. It is not known whether it took effect.",
        )

    /**
     * Makes every tool call answered by exactly the results that follow it, for providers that
     * reject a transcript otherwise. A call without a result (an aborted turn, a turn stopped by a
     * pending intent, or a process death) gets a synthetic error result; a result that answers no
     * call of the preceding assistant turn is dropped.
     */
    fun answerDanglingToolCalls(items: List<ConversationItem>): List<ConversationItem> =
        buildList {
            var index = 0
            while (index < items.size) {
                val item = items[index]
                index++
                when (item) {
                    is AssistantTurn -> {
                        add(item)
                        val calls = item.toolCalls
                        if (calls.isEmpty()) continue
                        val following = items.getOrNull(index) as? ToolResults
                        if (following != null) index++
                        val answered = following?.results?.associateBy { it.callId }.orEmpty()
                        add(
                            ToolResults(
                                calls.map { call ->
                                    answered[call.callId]
                                        ?: ToolResult(
                                            callId = call.callId,
                                            wireName = call.wireName,
                                            functionId = call.functionId ?: call.wireName,
                                            result = UNANSWERED_CALL_RESULT,
                                            status = ToolOutcome.NOT_EXECUTED,
                                            reason = ToolFailureReason.INTERRUPTED,
                                        )
                                },
                            ),
                        )
                    }
                    is ToolResults -> Unit
                    is ConversationItem.UserMessage -> add(item)
                }
            }
        }
}
