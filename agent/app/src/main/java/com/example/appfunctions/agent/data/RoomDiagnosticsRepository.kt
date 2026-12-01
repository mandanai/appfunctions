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
package com.example.appfunctions.agent.data

import com.example.appfunctions.agent.data.db.dao.DiagnosticsDao
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticRun
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsClock
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsRepository
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsSettings
import com.example.appfunctions.agent.domain.diagnostics.RunSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import javax.inject.Inject

class RoomDiagnosticsRepository
    @Inject
    constructor(
        private val dao: DiagnosticsDao,
        private val clock: DiagnosticsClock,
    ) : DiagnosticsRepository {
        override fun observeRuns(): Flow<List<RunSummary>> = dao.observeRuns().map { runs -> runs.map { it.toSummary() } }

        override fun observeRun(correlationId: String): Flow<DiagnosticRun?> =
            combine(dao.observeRun(correlationId), dao.observeEvents(correlationId)) { run, events ->
                run?.let { DiagnosticRun(it.toSummary(), events.map { event -> event.toEvent() }) }
            }

        override suspend fun allRuns(): List<DiagnosticRun> {
            val events = dao.allEvents().groupBy { it.correlationId }
            return dao.allRuns().map { run -> DiagnosticRun(run.toSummary(), events[run.correlationId].orEmpty().map { it.toEvent() }) }
        }

        override suspend fun prune(settings: DiagnosticsSettings) {
            val limits = settings.validated()
            dao.deleteRunsStartedBefore(clock.nowEpochMillis() - limits.retentionMillis)
            dao.deleteRunsBeyond(limits.maxRuns)
        }

        override suspend fun clear() = dao.deleteAllRuns()
    }
