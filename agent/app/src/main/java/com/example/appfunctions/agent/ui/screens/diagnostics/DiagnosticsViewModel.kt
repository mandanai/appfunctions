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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsSettings
import com.example.appfunctions.agent.domain.diagnostics.ExportDiagnosticsUseCase
import com.example.appfunctions.agent.domain.diagnostics.ManageDiagnosticsSettingsUseCase
import com.example.appfunctions.agent.domain.diagnostics.ObserveDiagnosticRunsUseCase
import com.example.appfunctions.agent.domain.diagnostics.PayloadInspectionStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The list of recorded runs, what is recorded and for how long, and copying or exporting it. */
@HiltViewModel
class DiagnosticsViewModel
    @Inject
    constructor(
        observeRuns: ObserveDiagnosticRunsUseCase,
        private val manageSettings: ManageDiagnosticsSettingsUseCase,
        private val exportDiagnostics: ExportDiagnosticsUseCase,
        private val payloadInspection: PayloadInspectionStore,
    ) : ViewModel() {
        val uiState: StateFlow<DiagnosticsUiState> =
            combine(
                observeRuns(),
                manageSettings.settings,
                payloadInspection.state,
                payloadInspection.payloads,
            ) { runs, settings, inspection, payloads ->
                DiagnosticsUiState(runs, settings, inspection, payloads.size)
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), DiagnosticsUiState())

        fun onEnabledChange(enabled: Boolean) = updateSettings { it.copy(enabled = enabled) }

        fun onRetentionDaysChange(days: Int) = updateSettings { it.copy(retentionDays = days) }

        fun onMaxRunsChange(runs: Int) = updateSettings { it.copy(maxRuns = runs) }

        fun onClear() {
            viewModelScope.launch { manageSettings.clear() }
        }

        fun onActivatePayloadInspection() {
            payloadInspection.activate()
        }

        fun onDeactivatePayloadInspection() {
            payloadInspection.deactivate()
        }

        /** The sanitized JSON of every stored run. */
        suspend fun exportText(): String = exportDiagnostics()

        private fun updateSettings(change: (DiagnosticsSettings) -> DiagnosticsSettings) {
            viewModelScope.launch { manageSettings.update(change(uiState.value.settings)) }
        }

        private companion object {
            const val STOP_TIMEOUT_MILLIS = 5_000L
        }
    }
