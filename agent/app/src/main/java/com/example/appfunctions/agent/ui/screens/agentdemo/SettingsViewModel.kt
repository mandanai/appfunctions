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
import com.example.appfunctions.agent.domain.providers.DiagnosticScope
import com.example.appfunctions.agent.domain.providers.ManageProviderProfilesUseCase
import com.example.appfunctions.agent.domain.providers.ProviderProfileItem
import com.example.appfunctions.agent.domain.providers.RunConnectionDiagnosticsUseCase
import com.example.appfunctions.agent.domain.tools.ConfirmationRules
import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.llm.gemini.live.GeminiLiveVoice
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** ViewModel for the Settings screen: agent preferences and the provider profile list. */
@HiltViewModel
class SettingsViewModel
    @Inject
    constructor(
        private val settingsRepository: SettingsRepository,
        private val manageProfiles: ManageProviderProfilesUseCase,
        private val diagnostics: RunConnectionDiagnosticsUseCase,
    ) : ViewModel() {
        private val checking = MutableStateFlow<Set<String>>(emptySet())

        val uiState: StateFlow<SettingsUiState> =
            combine(
                settingsRepository.serviceTier,
                settingsRepository.progressiveToolDisclosure,
                settingsRepository.geminiLiveVoice,
                manageProfiles.observeItems(),
                settingsRepository.agentLoopLimits,
                settingsRepository.confirmationRules,
                checking,
                settingsRepository.geminiImagePromptsAllowed,
            ) { values ->
                @Suppress("UNCHECKED_CAST")
                val serviceTier = values[0] as ServiceTier
                val progressiveToolDisclosure = values[1] as Boolean
                val geminiLiveVoice = values[2] as GeminiLiveVoice
                val providers = values[3] as List<ProviderProfileItem>
                val limits = values[4] as AgentLoopLimits
                val rules = values[5] as ConfirmationRules
                val checkingProviders = values[6] as Set<String>
                val imagePromptsAllowed = values[7] as Boolean
                SettingsUiState(
                    serviceTier = serviceTier,
                    progressiveToolDisclosure = progressiveToolDisclosure,
                    geminiImagePromptsAllowed = imagePromptsAllowed,
                    geminiLiveVoice = geminiLiveVoice,
                    providers = providers,
                    checkingProviders = checkingProviders,
                    agentLoopLimits = limits,
                    confirmationRules = rules,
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

        fun setGeminiImagePromptsAllowed(allowed: Boolean) {
            viewModelScope.launch { settingsRepository.setGeminiImagePromptsAllowed(allowed) }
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

        /** Sets whether calls of [risk] are asked about first; the categories that are always asked about are ignored. */
        fun setConfirmationRequired(
            risk: RiskCategory,
            required: Boolean,
        ) {
            viewModelScope.launch {
                val current = settingsRepository.confirmationRules.first()
                val updated =
                    when (risk) {
                        RiskCategory.READ_ONLY -> current.copy(readOnly = required)
                        RiskCategory.STATE_CHANGING -> current.copy(stateChanging = required)
                        else -> current
                    }
                settingsRepository.setConfirmationRules(updated)
            }
        }

        fun restoreAgentLoopLimits() {
            viewModelScope.launch { settingsRepository.setAgentLoopLimits(AgentLoopLimits()) }
        }

        /** Makes [profileId] the profile new conversations start on. */
        fun setActiveProvider(profileId: String) {
            viewModelScope.launch { manageProfiles.setActive(profileId) }
        }

        /**
         * Checks that the saved profile's server answers, accepts its credentials and offers its model. It
         * only reads the model list, so it never costs quota; the full test lives in the profile's editor.
         */
        fun checkProviderConnection(profileId: String) {
            if (profileId in checking.value) return
            viewModelScope.launch {
                val profile = manageProfiles.get(profileId) ?: return@launch
                checking.update { it + profileId }
                try {
                    diagnostics(profile, typedSecret = null, headerSecrets = emptyMap(), scope = DiagnosticScope.CHECK)
                } finally {
                    checking.update { it - profileId }
                }
            }
        }

        fun duplicateProvider(profileId: String) {
            viewModelScope.launch { manageProfiles.duplicate(profileId) }
        }

        fun deleteProvider(profileId: String) {
            viewModelScope.launch { manageProfiles.delete(profileId) }
        }

        fun restoreDefaultGemini() {
            viewModelScope.launch { manageProfiles.restoreDefaultGemini() }
        }

        fun clearAllCredentials() {
            viewModelScope.launch { manageProfiles.clearAllCredentials() }
        }
    }
