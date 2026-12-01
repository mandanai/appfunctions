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

/** Keeps every run in memory so a test can assert what was recorded, in order. */
class FakeDiagnosticsRecorder : DiagnosticsRecorder {
    class Run(
        val kind: RunKind,
        val threadId: String,
        val messageId: String?,
    ) : TraceHandle {
        override val correlationId: String = "run-$threadId"
        val events = mutableListOf<TraceEvent>()
        var provider: RunProvider? = null
        var outcome: RunOutcome? = null
        var endCalls = 0

        val types: List<TraceEventType> get() = events.map { it.type }

        override suspend fun setProvider(provider: RunProvider) {
            this.provider = provider
        }

        override suspend fun record(event: TraceEvent) {
            events += event
        }

        override suspend fun end(
            status: RunStatus,
            category: DiagnosticErrorCategory?,
        ) {
            endCalls++
            if (outcome == null) outcome = RunOutcome(status, category)
        }

        fun of(type: TraceEventType): List<TraceEvent> = events.filter { it.type == type }
    }

    val runs = mutableListOf<Run>()
    var enabled = true

    val last: Run get() = runs.last()

    override suspend fun begin(
        kind: RunKind,
        threadId: String,
        messageId: String?,
    ): TraceHandle = if (enabled) Run(kind, threadId, messageId).also(runs::add) else TraceHandle.NONE
}
