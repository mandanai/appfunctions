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
package com.example.appfunctions.agent.ui.screens.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.appfunctions.agent.domain.policy.DataSharingState
import com.example.appfunctions.agent.domain.policy.ManageDataSharingPolicyUseCase
import com.example.appfunctions.agent.domain.policy.MetadataLevel
import com.example.appfunctions.agent.domain.policy.ResultLevel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** ViewModel for the data-sharing screen: what the model may be told about each app, and which of the agent's own tools run. */
@HiltViewModel
class DataSharingPolicyViewModel
    @Inject
    constructor(
        private val policy: ManageDataSharingPolicyUseCase,
    ) : ViewModel() {
        val uiState: StateFlow<DataSharingState> =
            policy.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), DataSharingState())

        fun onMetadataChange(
            packageName: String,
            level: MetadataLevel,
        ) {
            viewModelScope.launch { policy.setMetadata(packageName, level) }
        }

        fun onResultsChange(
            packageName: String,
            level: ResultLevel,
        ) {
            viewModelScope.launch { policy.setResults(packageName, level) }
        }

        fun onInternalToolChange(
            functionId: String,
            enabled: Boolean,
        ) {
            viewModelScope.launch { policy.setInternalToolEnabled(functionId, enabled) }
        }

        private companion object {
            const val STOP_TIMEOUT_MILLIS = 5_000L
        }
    }
