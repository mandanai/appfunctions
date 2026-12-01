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
package com.example.appfunctions.agent.domain.diagnostics

/** One model request of a run, as the detail screen tabulates it. */
data class LlmRequestRow(
    val iteration: Int,
    val durationMillis: Long? = null,
    val httpStatus: Int? = null,
    val attempts: Int? = null,
    val finishReason: String? = null,
    val totalTokens: Int? = null,
    val toolCallCount: Int? = null,
    val errorCategory: DiagnosticErrorCategory? = null,
)

/** One tool call of a run: whether it was refused, what the person decided and how its execution ended. */
data class ToolCallRow(
    val callId: String,
    val functionId: String?,
    val rejectedReason: String? = null,
    val confirmation: String? = null,
    val confirmationWaitMillis: Long? = null,
    val outcome: String? = null,
    val reason: String? = null,
    val executionMillis: Long? = null,
    val errorCategory: DiagnosticErrorCategory? = null,
)

data class RunBreakdown(
    val llmRequests: List<LlmRequestRow>,
    val toolCalls: List<ToolCallRow>,
) {
    companion object {
        fun from(events: List<TraceEvent>): RunBreakdown {
            val requests = mutableListOf<LlmRequestRow>()
            val calls = mutableListOf<ToolCallRow>()
            var awaitingConfirmation: Int? = null

            fun updateRequest(change: (LlmRequestRow) -> LlmRequestRow) {
                if (requests.isNotEmpty()) requests[requests.lastIndex] = change(requests.last())
            }

            fun indexOfCall(callId: String?): Int? = calls.indexOfLast { it.callId == callId }.takeIf { it >= 0 }

            fun updateCall(
                callId: String?,
                change: (ToolCallRow) -> ToolCallRow,
            ) {
                indexOfCall(callId)?.let { calls[it] = change(calls[it]) }
            }

            for (event in events) {
                when (event.type) {
                    TraceEventType.LLM_REQUEST_STARTED -> requests += LlmRequestRow(iteration = event.count ?: (requests.size + 1))
                    TraceEventType.LLM_RESPONSE_RECEIVED ->
                        updateRequest {
                            it.copy(
                                durationMillis = event.durationMillis,
                                httpStatus = event.httpStatus,
                                attempts = event.attempts,
                                finishReason = event.status,
                                totalTokens = event.totalTokens,
                                toolCallCount = event.count,
                            )
                        }
                    TraceEventType.LLM_REQUEST_FAILED ->
                        updateRequest {
                            it.copy(
                                durationMillis = event.durationMillis,
                                httpStatus = event.httpStatus,
                                attempts = event.attempts,
                                errorCategory = event.errorCategory,
                            )
                        }
                    TraceEventType.TOOL_CALL_VALIDATED -> calls += ToolCallRow(event.callId.orEmpty(), event.functionId)
                    TraceEventType.TOOL_CALL_REJECTED ->
                        calls +=
                            ToolCallRow(
                                event.callId.orEmpty(),
                                event.functionId,
                                rejectedReason = event.reason,
                                errorCategory = event.errorCategory,
                            )
                    TraceEventType.CONFIRMATION_REQUESTED -> awaitingConfirmation = indexOfCall(event.callId)
                    TraceEventType.CONFIRMATION_RESOLVED -> {
                        awaitingConfirmation?.let {
                            calls[it] = calls[it].copy(confirmation = event.status, confirmationWaitMillis = event.durationMillis)
                        }
                        awaitingConfirmation = null
                    }
                    TraceEventType.APPFUNCTION_EXECUTION_COMPLETED ->
                        updateCall(event.callId) {
                            it.copy(
                                outcome = event.status,
                                reason = event.reason,
                                executionMillis = event.durationMillis,
                                errorCategory = event.errorCategory,
                            )
                        }
                    else -> Unit
                }
            }
            return RunBreakdown(requests, calls)
        }
    }
}
