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

/** Reads and maintains the stored runs; writing a run goes through [DiagnosticsRecorder]. */
interface DiagnosticsRepository {
    /** All runs, newest first. */
    fun observeRuns(): Flow<List<RunSummary>>

    /** The run with its events, or null once it has been pruned or never existed. */
    fun observeRun(correlationId: String): Flow<DiagnosticRun?>

    suspend fun allRuns(): List<DiagnosticRun>

    /** Drops runs older than the retention and the oldest beyond the cap. */
    suspend fun prune(settings: DiagnosticsSettings)

    suspend fun clear()
}
