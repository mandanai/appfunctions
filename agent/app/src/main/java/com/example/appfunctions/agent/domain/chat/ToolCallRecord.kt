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

/** How a tool call stands, as far as the transcript says; [PENDING] has no result yet, because it is running or was cut short. */
enum class ToolCallState { PENDING, SUCCEEDED, FAILED, NOT_EXECUTED, UNCERTAIN, REJECTED }

/** One call the model made to a tool, with what came of it, for showing in the chat. */
data class ToolCallRecord(
    val callId: String,
    val wireName: String,
    val functionId: String?,
    val packageName: String?,
    val arguments: String,
    val state: ToolCallState,
    val result: String?,
    val reason: String?,
    val durationMillis: Long?,
    val imageCount: Int,
    val requestedAt: Long,
)

private fun ToolOutcome.toState(): ToolCallState =
    when (this) {
        ToolOutcome.SUCCEEDED -> ToolCallState.SUCCEEDED
        ToolOutcome.FAILED -> ToolCallState.FAILED
        ToolOutcome.NOT_EXECUTED -> ToolCallState.NOT_EXECUTED
        ToolOutcome.UNCERTAIN -> ToolCallState.UNCERTAIN
        ToolOutcome.REJECTED -> ToolCallState.REJECTED
    }

/** The calls of a transcript, in the order the model made them, each paired with its result by call ID. */
fun List<TimedConversationItem>.toToolCallRecords(): List<ToolCallRecord> {
    val results = HashMap<String, ToolResult>()
    forEach { timed -> (timed.item as? ConversationItem.ToolResults)?.results?.forEach { results[it.callId] = it } }
    return flatMap { timed ->
        val turn = timed.item as? ConversationItem.AssistantTurn ?: return@flatMap emptyList()
        turn.parts.filterIsInstance<AssistantPart.ToolCall>().map { call ->
            val result = results[call.callId]
            ToolCallRecord(
                callId = call.callId,
                wireName = call.wireName,
                functionId = call.functionId,
                packageName = call.packageName,
                arguments = call.rawArguments,
                state = result?.status?.toState() ?: ToolCallState.PENDING,
                result = result?.result,
                reason = result?.reason,
                durationMillis = result?.durationMillis,
                imageCount = result?.imageCount ?: 0,
                requestedAt = timed.createdAt,
            )
        }
    }
}
