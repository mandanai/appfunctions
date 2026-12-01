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

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.appfunctions.agent.domain.diagnostics.ExportDiagnosticsUseCase
import com.example.appfunctions.agent.domain.diagnostics.GetDiagnosticRunUseCase
import com.example.appfunctions.agent.domain.diagnostics.PayloadInspectionState
import com.example.appfunctions.agent.domain.diagnostics.PayloadInspectionStore
import com.example.appfunctions.agent.domain.diagnostics.RunBreakdown
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/** One recorded run: its summary, requests, tool calls and timeline, and copying or exporting just that run. */
@HiltViewModel
class DiagnosticsRunViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        getRun: GetDiagnosticRunUseCase,
        private val exportDiagnostics: ExportDiagnosticsUseCase,
        payloadInspection: PayloadInspectionStore,
    ) : ViewModel() {
        private val correlationId: String = checkNotNull(savedStateHandle[ARG_ID])

        val uiState: StateFlow<DiagnosticsRunUiState> =
            combine(getRun(correlationId), payloadInspection.payloads, payloadInspection.state) { run, payloads, inspection ->
                DiagnosticsRunUiState(
                    loaded = true,
                    run = run,
                    breakdown = run?.let { RunBreakdown.from(it.events) } ?: RunBreakdown(emptyList(), emptyList()),
                    payloads = payloads.filter { it.correlationId == correlationId },
                    payloadInspectionActive = inspection is PayloadInspectionState.Active,
                )
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), DiagnosticsRunUiState())

        /** The sanitized JSON of this run. */
        suspend fun exportText(): String = exportDiagnostics(correlationId)

        companion object {
            const val ARG_ID = "id"
            private const val STOP_TIMEOUT_MILLIS = 5_000L
        }
    }
