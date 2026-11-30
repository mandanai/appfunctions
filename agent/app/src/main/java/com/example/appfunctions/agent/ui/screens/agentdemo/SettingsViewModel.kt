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
package com.example.appfunctions.agent.ui.screens.agentdemo

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.appfunctions.agent.data.ServiceTier
import com.example.appfunctions.agent.data.SettingsRepository
import com.example.appfunctions.agent.domain.execution.AgentLoopLimits
import com.example.appfunctions.agent.domain.execution.LimitField
import com.example.appfunctions.agent.domain.providers.ManageProviderProfilesUseCase
import com.example.appfunctions.agent.llm.gemini.live.GeminiLiveVoice
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** ViewModel for the Settings screen: agent preferences and the provider profile list. */
@HiltViewModel
class SettingsViewModel
    @Inject
    constructor(
        private val settingsRepository: SettingsRepository,
        private val manageProfiles: ManageProviderProfilesUseCase,
    ) : ViewModel() {
        val uiState: StateFlow<SettingsUiState> =
            combine(
                settingsRepository.serviceTier,
                settingsRepository.progressiveToolDisclosure,
                settingsRepository.geminiLiveVoice,
                manageProfiles.observeItems(),
                settingsRepository.agentLoopLimits,
            ) { serviceTier, progressiveToolDisclosure, geminiLiveVoice, providers, limits ->
                SettingsUiState(
                    serviceTier = serviceTier,
                    progressiveToolDisclosure = progressiveToolDisclosure,
                    geminiLiveVoice = geminiLiveVoice,
                    providers = providers,
                    agentLoopLimits = limits,
                )
            }
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = SettingsUiState(),
                )

        fun setServiceTier(tier: ServiceTier) {
            viewModelScope.launch { settingsRepository.setServiceTier(tier) }
        }

        fun setProgressiveToolDisclosure(enabled: Boolean) {
            viewModelScope.launch { settingsRepository.setProgressiveToolDisclosure(enabled) }
        }

        fun setGeminiLiveVoice(voice: GeminiLiveVoice) {
            viewModelScope.launch { settingsRepository.setGeminiLiveVoice(voice) }
        }

        fun setAgentLoopLimit(
            field: LimitField,
            value: Long,
        ) {
            viewModelScope.launch {
                val current = settingsRepository.agentLoopLimits.first()
                settingsRepository.setAgentLoopLimits(field.set(current, value))
            }
        }

        fun restoreAgentLoopLimits() {
            viewModelScope.launch { settingsRepository.setAgentLoopLimits(AgentLoopLimits()) }
        }

        /** Makes [profileId] the profile new conversations start on. */
        fun setActiveProvider(profileId: String) {
            viewModelScope.launch { manageProfiles.setActive(profileId) }
        }

        fun restoreDefaultGemini() {
            viewModelScope.launch { manageProfiles.restoreDefaultGemini() }
        }

        fun clearAllCredentials() {
            viewModelScope.launch { manageProfiles.clearAllCredentials() }
        }
    }
