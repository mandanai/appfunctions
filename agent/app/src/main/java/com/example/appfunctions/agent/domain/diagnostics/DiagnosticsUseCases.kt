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

import com.example.appfunctions.agent.data.SettingsRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

class ObserveDiagnosticRunsUseCase
    @Inject
    constructor(private val repository: DiagnosticsRepository) {
        operator fun invoke(): Flow<List<RunSummary>> = repository.observeRuns()
    }

class GetDiagnosticRunUseCase
    @Inject
    constructor(private val repository: DiagnosticsRepository) {
        operator fun invoke(correlationId: String): Flow<DiagnosticRun?> = repository.observeRun(correlationId)
    }

/** Reads and changes what diagnostics record, and keeps the stored runs within it. */
class ManageDiagnosticsSettingsUseCase
    @Inject
    constructor(
        private val settingsRepository: SettingsRepository,
        private val repository: DiagnosticsRepository,
    ) {
        val settings: Flow<DiagnosticsSettings> = settingsRepository.diagnosticsSettings

        /** Saves [settings] within what is allowed. Turning recording off deletes what was recorded; shorter limits apply at once. */
        suspend fun update(settings: DiagnosticsSettings) {
            val limits = settings.validated()
            settingsRepository.setDiagnosticsSettings(limits)
            if (limits.enabled) repository.prune(limits) else repository.clear()
        }

        suspend fun clear() = repository.clear()
    }
