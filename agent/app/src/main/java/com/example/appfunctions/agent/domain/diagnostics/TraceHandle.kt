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

import javax.inject.Inject

/**
 * Where one run records what it does. Recording never fails the run: an implementation logs a storage
 * problem and carries on, but lets cancellation through.
 */
interface TraceHandle {
    val correlationId: String

    suspend fun setProvider(provider: RunProvider)

    /** Records [event], stamping it with the time since the run began. */
    suspend fun record(event: TraceEvent)

    /** Closes the run. A second call is ignored, so every exit path may call it. */
    suspend fun end(
        status: RunStatus,
        category: DiagnosticErrorCategory? = null,
    )

    /** What a run records to when diagnostics are off. */
    data object NONE : TraceHandle {
        override val correlationId: String = ""

        override suspend fun setProvider(provider: RunProvider) = Unit

        override suspend fun record(event: TraceEvent) = Unit

        override suspend fun end(
            status: RunStatus,
            category: DiagnosticErrorCategory?,
        ) = Unit
    }
}

fun interface DiagnosticsRecorder {
    /** Starts a run; the handle is [TraceHandle.NONE] when recording is off. */
    suspend fun begin(
        kind: RunKind,
        threadId: String,
        messageId: String?,
    ): TraceHandle
}

/** Wall-clock time, for stamping when a run began and for retention by age. */
open class DiagnosticsClock
    @Inject
    constructor() {
        open fun nowEpochMillis(): Long = System.currentTimeMillis()
    }
