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

import com.example.appfunctions.agent.llm.core.FinishReason
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.TokenUsage
import com.example.appfunctions.agent.llm.core.ToolOutcome
import com.example.appfunctions.agent.llm.core.TransportInfo

/** One place that decides which field of a [TraceEvent] holds what, so recording sites can't disagree. */
object TraceEvents {
    fun messageReceived() = TraceEvent(TraceEventType.MESSAGE_RECEIVED)

    fun discoveryCompleted(
        functionCount: Int,
        durationMillis: Long,
        progressive: Boolean,
    ) = TraceEvent(
        TraceEventType.DISCOVERY_COMPLETED,
        count = functionCount,
        durationMillis = durationMillis,
        status = if (progressive) PROGRESSIVE else FULL,
    )

    fun toolSchemaGenerated(
        toolCount: Int,
        cutByBudget: Boolean,
        reason: SchemaReason,
    ) = TraceEvent(
        TraceEventType.TOOL_SCHEMA_GENERATED,
        count = toolCount,
        status = if (cutByBudget) CUT_BY_BUDGET else FULL,
        reason = reason.name,
    )

    fun llmRequestStarted(iteration: Int) = TraceEvent(TraceEventType.LLM_REQUEST_STARTED, count = iteration)

    fun llmResponseReceived(
        durationMillis: Long,
        transport: TransportInfo?,
        finishReason: FinishReason,
        usage: TokenUsage?,
        toolCallCount: Int,
    ) = TraceEvent(
        TraceEventType.LLM_RESPONSE_RECEIVED,
        durationMillis = durationMillis,
        httpStatus = transport?.httpStatus,
        attempts = transport?.attempts,
        status = finishReason.name,
        count = toolCallCount,
        promptTokens = usage?.promptTokens,
        completionTokens = usage?.completionTokens,
        totalTokens = usage?.totalTokens,
    )

    fun llmRequestFailed(
        durationMillis: Long,
        transport: TransportInfo?,
        error: LlmError,
    ) = TraceEvent(
        TraceEventType.LLM_REQUEST_FAILED,
        durationMillis = durationMillis,
        httpStatus = transport?.httpStatus ?: (error as? LlmError.Server)?.status,
        attempts = transport?.attempts,
        errorCategory = error.toDiagnosticCategory(),
    )

    fun toolCallValidated(
        functionId: String,
        callId: String,
    ) = TraceEvent(TraceEventType.TOOL_CALL_VALIDATED, functionId = functionId, callId = callId)

    fun toolCallRejected(
        functionId: String?,
        callId: String,
        reason: String,
    ) = TraceEvent(
        TraceEventType.TOOL_CALL_REJECTED,
        functionId = functionId,
        callId = callId,
        reason = reason,
        errorCategory = toolFailureCategory(reason),
    )

    fun confirmationRequested(
        functionId: String,
        callId: String,
    ) = TraceEvent(TraceEventType.CONFIRMATION_REQUESTED, functionId = functionId, callId = callId)

    fun confirmationResolved(
        decision: String,
        waitMillis: Long,
    ) = TraceEvent(TraceEventType.CONFIRMATION_RESOLVED, status = decision, durationMillis = waitMillis)

    fun executionStarted(
        functionId: String,
        callId: String,
    ) = TraceEvent(TraceEventType.APPFUNCTION_EXECUTION_STARTED, functionId = functionId, callId = callId)

    fun executionCompleted(
        functionId: String,
        callId: String,
        durationMillis: Long,
        outcome: ToolOutcome,
        reason: String?,
    ) = TraceEvent(
        TraceEventType.APPFUNCTION_EXECUTION_COMPLETED,
        functionId = functionId,
        callId = callId,
        durationMillis = durationMillis,
        status = outcome.name,
        reason = reason,
        errorCategory = toolFailureCategory(reason),
    )

    fun toolResultsSubmitted(count: Int) = TraceEvent(TraceEventType.TOOL_RESULTS_SUBMITTED, count = count)

    fun finalResponseReceived() = TraceEvent(TraceEventType.FINAL_RESPONSE_RECEIVED)

    fun runEnded(
        status: RunStatus,
        category: DiagnosticErrorCategory?,
    ) = TraceEvent(TraceEventType.RUN_ENDED, status = status.name, errorCategory = category)

    private const val FULL = "FULL"
    private const val PROGRESSIVE = "PROGRESSIVE"
    private const val CUT_BY_BUDGET = "CUT_BY_BUDGET"
}
