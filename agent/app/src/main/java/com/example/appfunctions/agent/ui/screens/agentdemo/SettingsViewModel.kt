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
import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.CredentialRepository
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.configuration.activeProviderType
import com.example.appfunctions.agent.llm.core.ConnectionTestResult
import com.example.appfunctions.agent.security.BaseUrlValidator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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
        private val profiles: ProviderProfileRepository,
        private val credentials: CredentialRepository,
    ) : ViewModel() {
        val geminiApiKeyState = TextFieldState()
        val openAiBaseUrlState = TextFieldState(ProviderProfile.OPENAI_BASE_URL)
        val openAiApiKeyState = TextFieldState()
        val openAiDefaultModelState = TextFieldState()

        private val openAiConnectionTest = MutableStateFlow<ConnectionTestUiState>(ConnectionTestUiState.Idle)
        private var connectionTestJob: Job? = null
        private var settingsLoaded = false
        private var storedGeminiKey = ""
        private var storedOpenAiKey = ""

        val uiState: StateFlow<SettingsUiState> =
            combine(
                profiles.activeProviderType,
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
                credentials.get(GEMINI_REF)?.reveal()?.takeIf { it.isNotEmpty() }?.let {
                    storedGeminiKey = it
                    geminiApiKeyState.setTextAndPlaceCursorAtEnd(it)
                }
                profiles.get(ProviderProfile.DEFAULT_OPENAI_COMPATIBLE_ID)?.let { openAi ->
                    openAi.baseUrl?.let(openAiBaseUrlState::setTextAndPlaceCursorAtEnd)
                    openAi.modelId?.let(openAiDefaultModelState::setTextAndPlaceCursorAtEnd)
                    credentials.get(OPENAI_REF)?.reveal()?.let {
                        storedOpenAiKey = it
                        openAiApiKeyState.setTextAndPlaceCursorAtEnd(it)
                    }
                }
                settingsLoaded = true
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
            if (apiKey == null && valid.host == ProviderProfile.OPENAI_HOST) {
                return ConnectionTestUiState.Failure(FailureReason.MissingApiKey)
            }
            val model = openAiDefaultModelState.text.toString().trim().takeIf { it.isNotEmpty() }
            val profile = openAiProfile().copy(baseUrl = valid.normalizedUrl, modelId = model)
            val configuration = ProviderConfiguration.OpenAiCompatible(profile, valid.normalizedUrl, apiKey?.let(::Secret))
            val provider = llmProviderFactory.create(configuration)
            return when (val result = provider.testConnection()) {
                is ConnectionTestResult.Success -> ConnectionTestUiState.Success(result.latencyMillis)
                is ConnectionTestResult.Failure -> ConnectionTestUiState.Failure(FailureReason.Error(result.error.message))
            }
        }

        fun saveSettings() {
            viewModelScope.launch {
                withContext(NonCancellable) {
                    if (!settingsLoaded) return@withContext
                    storedGeminiKey = storeCredential(GEMINI_REF, geminiApiKeyState.text.toString(), storedGeminiKey)
                    saveOpenAiProfile()
                }
            }
        }

        /** Writes the credential only if it differs from [stored], since each write re-encrypts and refreshes dependents. */
        private suspend fun storeCredential(
            ref: CredentialRef,
            value: String,
            stored: String,
        ): String {
            val trimmed = value.trim()
            if (trimmed == stored) return stored
            if (trimmed.isEmpty()) credentials.delete(ref) else credentials.put(ref, Secret(trimmed))
            return trimmed
        }

        private suspend fun openAiProfile(): ProviderProfile =
            profiles.get(ProviderProfile.DEFAULT_OPENAI_COMPATIBLE_ID)
                ?: ProviderProfile(
                    id = ProviderProfile.DEFAULT_OPENAI_COMPATIBLE_ID,
                    displayName = LlmProviderName.OPENAI_COMPATIBLE.displayName,
                    providerType = LlmProviderName.OPENAI_COMPATIBLE,
                )

        /** Keeps the single OpenAI-compatible profile in step with the form, without creating one nobody filled in. */
        private suspend fun saveOpenAiProfile() {
            val baseUrl = openAiBaseUrlState.text.toString().trim()
            val apiKey = openAiApiKeyState.text.toString().trim().takeIf { it.isNotEmpty() }
            val model = openAiDefaultModelState.text.toString().trim().takeIf { it.isNotEmpty() }
            val exists = profiles.get(ProviderProfile.DEFAULT_OPENAI_COMPATIBLE_ID) != null
            if (!exists && baseUrl == ProviderProfile.OPENAI_BASE_URL && apiKey == null && model == null) return
            profiles.upsert(openAiProfile().copy(baseUrl = baseUrl, modelId = model, credentialRef = apiKey?.let { OPENAI_REF }))
            storedOpenAiKey = storeCredential(OPENAI_REF, apiKey.orEmpty(), storedOpenAiKey)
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

        private companion object {
            val GEMINI_REF = CredentialRef(ProviderProfile.DEFAULT_GEMINI_ID)
            val OPENAI_REF = CredentialRef(ProviderProfile.DEFAULT_OPENAI_COMPATIBLE_ID)
        }
    }
