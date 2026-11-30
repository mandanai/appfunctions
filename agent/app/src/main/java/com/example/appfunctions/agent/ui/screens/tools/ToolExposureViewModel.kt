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
import com.example.appfunctions.agent.domain.tools.ExecutionMode
import com.example.appfunctions.agent.domain.tools.FunctionFilter
import com.example.appfunctions.agent.domain.tools.InspectedFunction
import com.example.appfunctions.agent.domain.tools.ObserveToolExposureUseCase
import com.example.appfunctions.agent.domain.tools.ToolExposureMode
import com.example.appfunctions.agent.domain.tools.ToolPolicy
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.domain.tools.UpdateToolExposureUseCase
import com.example.appfunctions.agent.domain.tools.filterBy
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** ViewModel for the tool exposure screen: which functions the model is offered, and what a request would carry. */
@HiltViewModel
class ToolExposureViewModel
    @Inject
    constructor(
        observeToolExposure: ObserveToolExposureUseCase,
        private val updateToolExposure: UpdateToolExposureUseCase,
    ) : ViewModel() {
        private val selectedProfileId = MutableStateFlow<String?>(null)
        private val expanded = MutableStateFlow<Set<ToolRef>>(emptySet())
        private val refreshing = MutableStateFlow(false)
        private val query = MutableStateFlow("")
        private val filter = MutableStateFlow(FunctionFilter.ALL)

        val uiState: StateFlow<ToolExposureUiState> =
            combine(
                observeToolExposure(selectedProfileId),
                expanded,
                refreshing,
                query,
                filter,
            ) { inspection, expandedFunctions, isRefreshing, text, kind ->
                ToolExposureUiState(
                    inspection = inspection,
                    expanded = expandedFunctions,
                    isRefreshing = isRefreshing,
                    query = text,
                    filter = kind,
                    visibleApps = inspection.apps.filterBy(text, kind),
                )
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ToolExposureUiState())

        fun onQueryChange(text: String) {
            query.value = text
        }

        fun onFilterChange(kind: FunctionFilter) {
            filter.value = kind
        }

        /** Sets how the agent treats [function]: run its calls, ask first, or never offer it. */
        fun onExecutionModeChange(
            function: InspectedFunction,
            mode: ExecutionMode,
        ) {
            viewModelScope.launch { updateToolExposure.setExecutionMode(function.ref, mode, function.policy) }
        }

        fun onAllowlistOnlyChange(enabled: Boolean) {
            viewModelScope.launch {
                updateToolExposure.setMode(if (enabled) ToolExposureMode.ALLOWLIST else ToolExposureMode.ALL_DISCOVERED)
            }
        }

        fun onPackageAllowedChange(
            packageName: String,
            allowed: Boolean,
        ) {
            viewModelScope.launch { updateToolExposure.setPackageAllowed(packageName, allowed) }
        }

        fun onFunctionOfferedChange(
            function: ToolRef,
            offered: Boolean,
        ) {
            viewModelScope.launch { updateToolExposure.setFunctionHidden(function, hidden = !offered) }
        }

        fun onPolicyChange(
            function: ToolRef,
            policy: ToolPolicy,
        ) {
            viewModelScope.launch { updateToolExposure.setPolicy(function, policy) }
        }

        fun onPolicyClear(function: ToolRef) {
            viewModelScope.launch { updateToolExposure.clearPolicy(function) }
        }

        fun onProfileSelected(profileId: String) {
            selectedProfileId.value = profileId
        }

        fun onToggleExpanded(function: ToolRef) {
            expanded.update { if (function in it) it - function else it + function }
        }

        fun onRefresh() {
            if (refreshing.value) return
            viewModelScope.launch {
                refreshing.value = true
                try {
                    updateToolExposure.refresh()
                } finally {
                    refreshing.value = false
                }
            }
        }

        private companion object {
            const val STOP_TIMEOUT_MILLIS = 5_000L
        }
    }
