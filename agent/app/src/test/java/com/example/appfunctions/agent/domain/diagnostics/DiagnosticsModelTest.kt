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

import com.example.appfunctions.agent.domain.execution.ToolFailureReason
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.NetworkFailureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiagnosticsModelTest {
    @Test
    fun `the aggregator counts requests, calls and tokens and takes confirmation waits out of the active time`() {
        val aggregator = RunAggregator()

        listOf(
            TraceEvents.llmRequestStarted(1),
            TraceEvent(TraceEventType.LLM_RESPONSE_RECEIVED, promptTokens = 10, completionTokens = 2, totalTokens = 12),
            TraceEvents.toolCallValidated("f", "c1"),
            TraceEvents.toolCallRejected("g", "c2", ToolFailureReason.INVALID_ARGUMENTS),
            TraceEvents.confirmationResolved("CONFIRMED", 300),
            TraceEvents.llmRequestStarted(2),
            TraceEvent(TraceEventType.LLM_RESPONSE_RECEIVED, promptTokens = 20, completionTokens = 3, totalTokens = 23),
        ).forEach(aggregator::accept)

        assertEquals(2, aggregator.iterations)
        assertEquals(2, aggregator.toolCallCount)
        assertEquals(30, aggregator.promptTokens)
        assertEquals(35, aggregator.totalTokens)
        assertEquals(700L, aggregator.activeDurationMillis(1_000))
        assertEquals(0L, aggregator.activeDurationMillis(100))
    }

    @Test
    fun `settings are brought within their bounds`() {
        val low = DiagnosticsSettings(retentionDays = -3, maxRuns = 0).validated()
        val high = DiagnosticsSettings(retentionDays = 999, maxRuns = 99_999).validated()

        assertEquals(DiagnosticsSettings.MIN_RETENTION_DAYS, low.retentionDays)
        assertEquals(DiagnosticsSettings.MIN_RUNS, low.maxRuns)
        assertEquals(DiagnosticsSettings.MAX_RETENTION_DAYS, high.retentionDays)
        assertEquals(DiagnosticsSettings.MAX_RUNS, high.maxRuns)
        assertEquals(7L * 86_400_000L, DiagnosticsSettings().retentionMillis)
    }

    @Test
    fun `every provider error maps to a category without its message`() {
        assertEquals(DiagnosticErrorCategory.AUTHENTICATION, LlmError.Authentication("x").toDiagnosticCategory())
        assertEquals(DiagnosticErrorCategory.RATE_LIMITED, LlmError.RateLimited("x").toDiagnosticCategory())
        assertEquals(DiagnosticErrorCategory.SERVER, LlmError.Server(503, "x").toDiagnosticCategory())
        assertEquals(DiagnosticErrorCategory.NETWORK_DNS, LlmError.Network("x", kind = NetworkFailureKind.DNS).toDiagnosticCategory())
        assertEquals(
            DiagnosticErrorCategory.NETWORK_TIMEOUT,
            LlmError.Network("x", kind = NetworkFailureKind.REQUEST_TIMEOUT).toDiagnosticCategory(),
        )
        assertEquals(DiagnosticErrorCategory.MALFORMED_RESPONSE, LlmError.MalformedResponse("x").toDiagnosticCategory())
        assertEquals(DiagnosticErrorCategory.UNSUPPORTED, LlmError.Unsupported("streaming").toDiagnosticCategory())
    }

    @Test
    fun `tool failure codes map to categories and a success or a hand-off is not a failure`() {
        assertNull(toolFailureCategory(null))
        assertNull(toolFailureCategory(ToolFailureReason.AWAITING_USER))
        assertEquals(DiagnosticErrorCategory.TOOL_VALIDATION, toolFailureCategory(ToolFailureReason.INVALID_ARGUMENTS))
        assertEquals(DiagnosticErrorCategory.TOOL_TIMEOUT, toolFailureCategory(ToolFailureReason.TIMEOUT))
        assertEquals(DiagnosticErrorCategory.USER_DENIED, toolFailureCategory(ToolFailureReason.USER_DENIED))
        assertEquals(DiagnosticErrorCategory.CONFIRMATION_EXPIRED, toolFailureCategory(ToolFailureReason.CONFIRMATION_UNAVAILABLE))
        assertEquals(DiagnosticErrorCategory.TOOL_EXECUTION, toolFailureCategory(ToolFailureReason.EXECUTION_ERROR))
        assertEquals(DiagnosticErrorCategory.TOOL_EXECUTION, toolFailureCategory("something_new"))
    }

    @Test
    fun `an event states the transport of a reply and falls back to the status inside a server error`() {
        val withTransport =
            TraceEvents.llmRequestFailed(10, com.example.appfunctions.agent.llm.core.TransportInfo(502, 3), LlmError.Server(502, "x"))
        val fromError = TraceEvents.llmRequestFailed(10, null, LlmError.Server(500, "x"))

        assertEquals(502, withTransport.httpStatus)
        assertEquals(3, withTransport.attempts)
        assertEquals(500, fromError.httpStatus)
        assertNull(fromError.attempts)
    }
}
