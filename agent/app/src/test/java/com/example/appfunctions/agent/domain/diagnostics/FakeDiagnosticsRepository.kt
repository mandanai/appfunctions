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

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

class FakeDiagnosticsRepository(initial: List<DiagnosticRun> = emptyList()) : DiagnosticsRepository {
    val runs = MutableStateFlow(initial)
    var prunedWith: DiagnosticsSettings? = null
    var clearCalls = 0

    override fun observeRuns(): Flow<List<RunSummary>> = runs.map { list -> list.map { it.summary } }

    override fun observeRun(correlationId: String): Flow<DiagnosticRun?> =
        runs.map { list ->
            list.firstOrNull {
                it.summary.correlationId == correlationId
            }
        }

    override suspend fun allRuns(): List<DiagnosticRun> = runs.value

    override suspend fun prune(settings: DiagnosticsSettings) {
        prunedWith = settings
    }

    override suspend fun clear() {
        clearCalls++
        runs.value = emptyList()
    }
}

fun sampleSummary(
    id: String = "run-1",
    status: RunStatus = RunStatus.SUCCEEDED,
) = RunSummary(
    correlationId = id,
    threadId = "thread-secret-id",
    messageId = "message-secret-id",
    kind = RunKind.CHAT,
    startedAtEpochMillis = 1_000,
    provider = RunProvider("OPENAI_COMPATIBLE", "gpt-4o", "https://gateway.example.com/v1", listOf("TOOL_CALLING", "STREAMING")),
    status = status,
    errorCategory = null,
    iterations = 2,
    toolCallCount = 1,
    totalDurationMillis = 900,
    activeDurationMillis = 800,
    promptTokens = 10,
    completionTokens = 5,
    totalTokens = 15,
    eventsTruncated = false,
)

fun sampleRun(
    id: String = "run-1",
    events: List<TraceEvent> =
        listOf(
            TraceEvents.messageReceived(),
            TraceEvent(
                TraceEventType.LLM_RESPONSE_RECEIVED,
                elapsedMillis = 300,
                durationMillis = 250,
                httpStatus = 200,
                attempts = 1,
                totalTokens = 15,
            ),
            TraceEvents.runEnded(RunStatus.SUCCEEDED, null),
        ),
) = DiagnosticRun(sampleSummary(id), events)
