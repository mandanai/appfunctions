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
package com.example.appfunctions.agent.domain.execution

import com.example.appfunctions.agent.domain.filterNotNullValues
import com.example.appfunctions.agent.domain.toArgumentsMap
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.ToolOutcome
import com.example.appfunctions.agent.llm.mapping.parseToolArguments

object UncertainCalls {
    /**
     * The calls a transcript left without a known outcome and that nothing has made good since: running one
     * again could do it twice, so the agent asks first. A later success of the same call clears it.
     */
    fun from(items: List<ConversationItem>): Set<CallKey> {
        val open = mutableSetOf<CallKey>()
        var calls = emptyList<AssistantPart.ToolCall>()
        for (item in items) {
            when (item) {
                is ConversationItem.AssistantTurn -> calls = item.toolCalls
                is ConversationItem.ToolResults ->
                    for (result in item.results) {
                        val call = calls.firstOrNull { it.callId == result.callId } ?: continue
                        val key = keyOf(call) ?: continue
                        when {
                            result.status == ToolOutcome.SUCCEEDED -> open -= key
                            result.status == ToolOutcome.UNCERTAIN && result.reason != ToolFailureReason.AWAITING_USER -> open += key
                        }
                    }
                is ConversationItem.UserMessage -> Unit
            }
        }
        return open
    }

    private fun keyOf(call: AssistantPart.ToolCall): CallKey? {
        val packageName = call.packageName ?: return null
        val functionId = call.functionId ?: return null
        val arguments = parseToolArguments(call.rawArguments).getOrNull() ?: return null
        return CallKey.of(ToolRef(packageName, functionId), arguments.toArgumentsMap().filterNotNullValues())
    }
}
