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

import com.example.appfunctions.agent.data.GeminiLiveVoice
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.ServiceTier
import com.example.appfunctions.agent.security.BaseUrlValidator

/** UI State for the Settings screen. */
data class SettingsUiState(
    val selectedProvider: LlmProviderName = LlmProviderName.GEMINI,
    val serviceTier: ServiceTier = ServiceTier.STANDARD,
    val progressiveToolDisclosure: Boolean = true,
    val geminiLiveVoice: GeminiLiveVoice = GeminiLiveVoice.DEFAULT,
    val openAiConnectionTest: ConnectionTestUiState = ConnectionTestUiState.Idle,
)

/** Progress and outcome of testing the OpenAI-compatible server settings. */
sealed interface ConnectionTestUiState {
    data object Idle : ConnectionTestUiState

    data object Testing : ConnectionTestUiState

    data class Success(val latencyMillis: Long) : ConnectionTestUiState

    data class Failure(val reason: FailureReason) : ConnectionTestUiState
}

sealed interface FailureReason {
    data object MissingApiKey : FailureReason

    data class InvalidUrl(val problem: BaseUrlValidator.Problem) : FailureReason

    data class Error(val message: String) : FailureReason
}
