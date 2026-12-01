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
package com.example.appfunctions.agent.ui.screens.diagnostics

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticErrorCategory
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticRun
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsSettings
import com.example.appfunctions.agent.domain.diagnostics.PayloadInspectionState
import com.example.appfunctions.agent.domain.diagnostics.RunBreakdown
import com.example.appfunctions.agent.domain.diagnostics.RunKind
import com.example.appfunctions.agent.domain.diagnostics.RunProvider
import com.example.appfunctions.agent.domain.diagnostics.RunStatus
import com.example.appfunctions.agent.domain.diagnostics.RunSummary
import com.example.appfunctions.agent.domain.diagnostics.SchemaReason
import com.example.appfunctions.agent.domain.diagnostics.TraceEvent
import com.example.appfunctions.agent.domain.diagnostics.TraceEventType
import com.example.appfunctions.agent.domain.diagnostics.TraceEvents
import com.example.appfunctions.agent.llm.core.FinishReason
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.TokenUsage
import com.example.appfunctions.agent.llm.core.TransportInfo
import com.example.appfunctions.agent.ui.theme.AppFunctionsAgentTheme

private val provider =
    RunProvider(
        providerType = "OPENAI_COMPATIBLE",
        modelId = "gpt-4o",
        endpoint = "https://gateway.example.com/v1",
        capabilities = listOf("TOOL_CALLING", "STREAMING", "PARALLEL_TOOL_CALLS"),
    )

private fun summary(
    id: String,
    status: RunStatus,
    category: DiagnosticErrorCategory? = null,
    kind: RunKind = RunKind.CHAT,
) = RunSummary(
    correlationId = id,
    threadId = "thread",
    messageId = null,
    kind = kind,
    startedAtEpochMillis = 1_767_261_600_000,
    provider = provider,
    status = status,
    errorCategory = category,
    iterations = 2,
    toolCallCount = 1,
    totalDurationMillis = 2_450,
    activeDurationMillis = 1_900,
    promptTokens = 820,
    completionTokens = 96,
    totalTokens = 916,
    eventsTruncated = false,
)

private val timeline =
    listOf(
        TraceEvents.messageReceived(),
        TraceEvents.discoveryCompleted(12, 38, progressive = false).copy(elapsedMillis = 40),
        TraceEvents.toolSchemaGenerated(12, cutByBudget = false, reason = SchemaReason.INITIAL).copy(elapsedMillis = 52),
        TraceEvents.llmRequestStarted(1).copy(elapsedMillis = 55),
        TraceEvents.llmResponseReceived(
            610,
            TransportInfo(200, 1),
            FinishReason.TOOL_CALLS,
            TokenUsage(500, 40, 540),
            1,
        ).copy(elapsedMillis = 670),
        TraceEvents.toolCallValidated("com.example.chat/sendMessage", "call_1").copy(elapsedMillis = 675),
        TraceEvents.confirmationRequested("com.example.chat/sendMessage", "call_1").copy(elapsedMillis = 680),
        TraceEvents.confirmationResolved("CONFIRMED", 550).copy(elapsedMillis = 1_230),
        TraceEvents.executionStarted("com.example.chat/sendMessage", "call_1").copy(elapsedMillis = 1_232),
        TraceEvent(
            TraceEventType.APPFUNCTION_EXECUTION_COMPLETED,
            elapsedMillis = 1_410,
            durationMillis = 178,
            functionId = "com.example.chat/sendMessage",
            callId = "call_1",
            status = "SUCCEEDED",
        ),
        TraceEvents.toolResultsSubmitted(1).copy(elapsedMillis = 1_415),
        TraceEvents.llmRequestStarted(2).copy(elapsedMillis = 1_416),
        TraceEvents.llmResponseReceived(
            1_000,
            TransportInfo(200, 2),
            FinishReason.STOP,
            TokenUsage(320, 56, 376),
            0,
        ).copy(elapsedMillis = 2_416),
        TraceEvents.finalResponseReceived().copy(elapsedMillis = 2_420),
        TraceEvents.runEnded(RunStatus.SUCCEEDED, null).copy(elapsedMillis = 2_450),
    )

private val formatter: (Long) -> String = { "Jan 1, 2026 10:00" }

/** Screenshot test for the diagnostics list with a succeeded, a failed and a stopped run. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun DiagnosticsScreenshotPreview() {
    AppFunctionsAgentTheme {
        DiagnosticsScreenContent(
            uiState =
                DiagnosticsUiState(
                    runs =
                        listOf(
                            summary("run-1", RunStatus.SUCCEEDED),
                            summary("run-2", RunStatus.FAILED, DiagnosticErrorCategory.AUTHENTICATION),
                            summary("run-3", RunStatus.STOPPED_LIMIT, DiagnosticErrorCategory.TURN_LIMIT, RunKind.LIVE),
                        ),
                    settings = DiagnosticsSettings(),
                    payloadInspection = PayloadInspectionState.Unavailable,
                ),
            snackbarHostState = remember { SnackbarHostState() },
            formatTimestamp = formatter,
            onBack = {},
        )
    }
}

/** Screenshot test for the diagnostics list with nothing recorded yet. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun DiagnosticsEmptyScreenshotPreview() {
    AppFunctionsAgentTheme {
        DiagnosticsScreenContent(
            uiState = DiagnosticsUiState(),
            snackbarHostState = remember { SnackbarHostState() },
            formatTimestamp = formatter,
            onBack = {},
        )
    }
}

/** Screenshot test for the diagnostics list while recording is off. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun DiagnosticsRecordingOffScreenshotPreview() {
    AppFunctionsAgentTheme {
        DiagnosticsScreenContent(
            uiState = DiagnosticsUiState(settings = DiagnosticsSettings(enabled = false)),
            snackbarHostState = remember { SnackbarHostState() },
            formatTimestamp = formatter,
            onBack = {},
        )
    }
}

/** Screenshot test for the diagnostics list in a debug build with payload inspection on. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun DiagnosticsPayloadInspectionScreenshotPreview() {
    AppFunctionsAgentTheme {
        DiagnosticsScreenContent(
            uiState =
                DiagnosticsUiState(
                    runs = listOf(summary("run-1", RunStatus.SUCCEEDED)),
                    payloadInspection = PayloadInspectionState.Active(expiresAtMillis = 3_600_000),
                    capturedPayloadCount = 3,
                ),
            snackbarHostState = remember { SnackbarHostState() },
            formatTimestamp = formatter,
            onBack = {},
        )
    }
}

/** Screenshot test for the details of a run with a confirmed call and two model requests. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun DiagnosticsRunScreenshotPreview() {
    AppFunctionsAgentTheme {
        DiagnosticsRunScreenContent(
            uiState =
                DiagnosticsRunUiState(
                    loaded = true,
                    run = DiagnosticRun(summary("1f6f7a52-0c1e-4c3a-8d0e-0a7f3d9f8e11", RunStatus.SUCCEEDED), timeline),
                    breakdown = RunBreakdown.from(timeline),
                ),
            snackbarHostState = remember { SnackbarHostState() },
            formatTimestamp = formatter,
            onBack = {},
        )
    }
}

/** Screenshot test for the details of a run that failed at its first request. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun DiagnosticsFailedRunScreenshotPreview() {
    val events =
        listOf(
            TraceEvents.messageReceived(),
            TraceEvents.llmRequestStarted(1).copy(elapsedMillis = 40),
            TraceEvents.llmRequestFailed(300, TransportInfo(401, 1), LlmError.Authentication("x")).copy(elapsedMillis = 340),
            TraceEvents.runEnded(RunStatus.FAILED, DiagnosticErrorCategory.AUTHENTICATION).copy(elapsedMillis = 345),
        )
    AppFunctionsAgentTheme {
        DiagnosticsRunScreenContent(
            uiState =
                DiagnosticsRunUiState(
                    loaded = true,
                    run = DiagnosticRun(summary("run-2", RunStatus.FAILED, DiagnosticErrorCategory.AUTHENTICATION), events),
                    breakdown = RunBreakdown.from(events),
                ),
            snackbarHostState = remember { SnackbarHostState() },
            formatTimestamp = formatter,
            onBack = {},
        )
    }
}

/** Screenshot test for the details of a run that is no longer stored. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun DiagnosticsRunMissingScreenshotPreview() {
    AppFunctionsAgentTheme {
        DiagnosticsRunScreenContent(
            uiState = DiagnosticsRunUiState(loaded = true),
            snackbarHostState = remember { SnackbarHostState() },
            formatTimestamp = formatter,
            onBack = {},
        )
    }
}
