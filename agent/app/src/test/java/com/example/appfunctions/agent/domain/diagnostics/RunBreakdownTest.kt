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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RunBreakdownTest {
    @Test
    fun `requests and calls are tabulated from a full timeline`() {
        val events =
            listOf(
                TraceEvents.messageReceived(),
                TraceEvents.llmRequestStarted(1),
                TraceEvent(
                    TraceEventType.LLM_RESPONSE_RECEIVED,
                    durationMillis = 400,
                    httpStatus = 200,
                    attempts = 2,
                    status = "TOOL_CALLS",
                    totalTokens = 30,
                    count = 1,
                ),
                TraceEvents.toolCallValidated("pkg#f", "c1"),
                TraceEvents.confirmationRequested("pkg#f", "c1"),
                TraceEvents.confirmationResolved("CONFIRMED", 1_500),
                TraceEvents.executionStarted("pkg#f", "c1"),
                TraceEvent(TraceEventType.APPFUNCTION_EXECUTION_COMPLETED, callId = "c1", durationMillis = 90, status = "SUCCEEDED"),
                TraceEvents.toolResultsSubmitted(1),
                TraceEvents.llmRequestStarted(2),
                TraceEvent(
                    TraceEventType.LLM_REQUEST_FAILED,
                    durationMillis = 50,
                    httpStatus = 429,
                    errorCategory = DiagnosticErrorCategory.RATE_LIMITED,
                ),
            )

        val breakdown = RunBreakdown.from(events)

        assertEquals(
            listOf(
                LlmRequestRow(1, 400, 200, 2, "TOOL_CALLS", 30, 1),
                LlmRequestRow(2, 50, 429, null, null, null, null, DiagnosticErrorCategory.RATE_LIMITED),
            ),
            breakdown.llmRequests,
        )
        assertEquals(
            listOf(
                ToolCallRow(
                    "c1",
                    "pkg#f",
                    confirmation = "CONFIRMED",
                    confirmationWaitMillis = 1_500,
                    outcome = "SUCCEEDED",
                    executionMillis = 90,
                ),
            ),
            breakdown.toolCalls,
        )
    }

    @Test
    fun `a refused call and a declined call have no execution`() {
        val breakdown =
            RunBreakdown.from(
                listOf(
                    TraceEvents.toolCallRejected("pkg#g", "c1", ToolFailureReason.INVALID_ARGUMENTS),
                    TraceEvents.toolCallValidated("pkg#f", "c2"),
                    TraceEvents.confirmationRequested("pkg#f", "c2"),
                    TraceEvents.confirmationResolved("DENIED", 200),
                ),
            )

        assertEquals(ToolFailureReason.INVALID_ARGUMENTS, breakdown.toolCalls[0].rejectedReason)
        assertEquals(DiagnosticErrorCategory.TOOL_VALIDATION, breakdown.toolCalls[0].errorCategory)
        assertEquals("DENIED", breakdown.toolCalls[1].confirmation)
        assertNull(breakdown.toolCalls[1].outcome)
    }

    @Test
    fun `a call id used again in a later round updates the latest call only`() {
        val breakdown =
            RunBreakdown.from(
                listOf(
                    TraceEvents.toolCallValidated("pkg#f", "call_1"),
                    TraceEvent(
                        TraceEventType.APPFUNCTION_EXECUTION_COMPLETED,
                        callId = "call_1",
                        durationMillis = 10,
                        status = "SUCCEEDED",
                    ),
                    TraceEvents.toolCallValidated("pkg#f", "call_1"),
                    TraceEvent(TraceEventType.APPFUNCTION_EXECUTION_COMPLETED, callId = "call_1", durationMillis = 20, status = "FAILED"),
                ),
            )

        assertEquals(listOf(10L, 20L), breakdown.toolCalls.map { it.executionMillis })
        assertEquals(listOf("SUCCEEDED", "FAILED"), breakdown.toolCalls.map { it.outcome })
    }

    @Test
    fun `an empty run has nothing to tabulate`() {
        assertEquals(RunBreakdown(emptyList(), emptyList()), RunBreakdown.from(emptyList()))
    }
}
