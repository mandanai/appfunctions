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

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.appfunctions.agent.data.GeminiLiveVoice
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.ServiceTier
import com.example.appfunctions.agent.data.SettingsRepository
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.llm.configuration.OpenAiSettings
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.core.ConnectionTestResult
import com.example.appfunctions.agent.security.BaseUrlValidator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** ViewModel for the Settings screen, managing API keys and provider selection. */
@HiltViewModel
class SettingsViewModel
    @Inject
    constructor(
        private val settingsRepository: SettingsRepository,
        private val llmProviderFactory: LlmProviderFactory,
    ) : ViewModel() {
        val geminiApiKeyState = TextFieldState()
        val openAiBaseUrlState = TextFieldState(OpenAiSettings.DEFAULT_BASE_URL)
        val openAiApiKeyState = TextFieldState()
        val openAiDefaultModelState = TextFieldState()

        private val openAiConnectionTest = MutableStateFlow<ConnectionTestUiState>(ConnectionTestUiState.Idle)
        private var connectionTestJob: Job? = null
        private var openAiSettingsLoaded = false

        val uiState: StateFlow<SettingsUiState> =
            combine(
                settingsRepository.selectedProvider,
                settingsRepository.serviceTier,
                settingsRepository.progressiveToolDisclosure,
                settingsRepository.geminiLiveVoice,
                openAiConnectionTest,
            ) { provider, serviceTier, progressiveToolDisclosure, geminiLiveVoice, connectionTest ->
                SettingsUiState(
                    selectedProvider = provider,
                    serviceTier = serviceTier,
                    progressiveToolDisclosure = progressiveToolDisclosure,
                    geminiLiveVoice = geminiLiveVoice,
                    openAiConnectionTest = connectionTest,
                )
            }
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000),
                    initialValue = SettingsUiState(),
                )

        init {
            viewModelScope.launch {
                val geminiKey = settingsRepository.geminiApiKey.firstOrNull()
                if (!geminiKey.isNullOrEmpty()) {
                    geminiApiKeyState.setTextAndPlaceCursorAtEnd(geminiKey)
                }
                settingsRepository.openAiSettings.firstOrNull()?.let { openAi ->
                    openAiBaseUrlState.setTextAndPlaceCursorAtEnd(openAi.baseUrl)
                    openAi.apiKey?.let(openAiApiKeyState::setTextAndPlaceCursorAtEnd)
                    openAi.defaultModel?.let(openAiDefaultModelState::setTextAndPlaceCursorAtEnd)
                    openAiSettingsLoaded = true
                }
            }
        }

        /** The problem with [baseUrl], or null if it can be used. */
        fun baseUrlProblem(baseUrl: String): BaseUrlValidator.Problem? =
            (BaseUrlValidator.validate(baseUrl) as? BaseUrlValidator.Result.Invalid)?.problem

        fun testOpenAiConnection() {
            connectionTestJob?.cancel()
            connectionTestJob =
                viewModelScope.launch {
                    openAiConnectionTest.value = ConnectionTestUiState.Testing
                    openAiConnectionTest.value = runOpenAiConnectionTest()
                }
        }

        private suspend fun runOpenAiConnectionTest(): ConnectionTestUiState {
            val valid =
                when (val result = BaseUrlValidator.validate(openAiBaseUrlState.text.toString())) {
                    is BaseUrlValidator.Result.Invalid ->
                        return ConnectionTestUiState.Failure(FailureReason.InvalidUrl(result.problem))
                    is BaseUrlValidator.Result.Valid -> result
                }
            val apiKey = openAiApiKeyState.text.toString().trim().takeIf { it.isNotEmpty() }
            if (apiKey == null && valid.host == OpenAiSettings.OPENAI_HOST) {
                return ConnectionTestUiState.Failure(FailureReason.MissingApiKey)
            }
            val provider =
                llmProviderFactory.create(
                    ProviderConfiguration.OpenAiCompatible(
                        baseUrl = valid.normalizedUrl,
                        apiKey = apiKey,
                        defaultModel = openAiDefaultModelState.text.toString().trim().takeIf { it.isNotEmpty() },
                    ),
                )
            return when (val result = provider.testConnection()) {
                is ConnectionTestResult.Success -> ConnectionTestUiState.Success(result.latencyMillis)
                is ConnectionTestResult.Failure -> ConnectionTestUiState.Failure(FailureReason.Error(result.error.message))
            }
        }

        fun saveSettings() {
            viewModelScope.launch {
                withContext(NonCancellable) {
                    settingsRepository.setGeminiApiKey(geminiApiKeyState.text.toString())
                    if (openAiSettingsLoaded) {
                        settingsRepository.setOpenAiSettings(
                            OpenAiSettings(
                                baseUrl = openAiBaseUrlState.text.toString().trim(),
                                apiKey = openAiApiKeyState.text.toString().trim().takeIf { it.isNotEmpty() },
                                defaultModel = openAiDefaultModelState.text.toString().trim().takeIf { it.isNotEmpty() },
                            ),
                        )
                    }
                }
            }
        }

        fun setSelectedProvider(provider: LlmProviderName) {
            viewModelScope.launch { settingsRepository.setSelectedProvider(provider) }
        }

        fun setServiceTier(tier: ServiceTier) {
            viewModelScope.launch { settingsRepository.setServiceTier(tier) }
        }

        fun setProgressiveToolDisclosure(enabled: Boolean) {
            viewModelScope.launch { settingsRepository.setProgressiveToolDisclosure(enabled) }
        }

        fun setGeminiLiveVoice(voice: GeminiLiveVoice) {
            viewModelScope.launch { settingsRepository.setGeminiLiveVoice(voice) }
        }
    }
