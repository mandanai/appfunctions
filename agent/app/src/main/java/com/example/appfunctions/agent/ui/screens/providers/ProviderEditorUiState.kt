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
package com.example.appfunctions.agent.ui.screens.providers

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.providers.CredentialState
import com.example.appfunctions.agent.domain.providers.DiagnosticScope
import com.example.appfunctions.agent.domain.providers.DiagnosticsReport
import com.example.appfunctions.agent.llm.configuration.ProfileProblem
import com.example.appfunctions.agent.llm.core.LlmError

/** Progress and outcome of testing the profile being edited against its server. */
sealed interface ConnectionTestUiState {
    data object Idle : ConnectionTestUiState

    data class Running(val scope: DiagnosticScope) : ConnectionTestUiState

    /** The draft has problems, so no request was made. */
    data object Invalid : ConnectionTestUiState

    data class Done(val report: DiagnosticsReport) : ConnectionTestUiState
}

/** The models the server offered for the profile being edited; loaded only when the person asks. */
sealed interface ModelListUiState {
    data object Idle : ModelListUiState

    data object Loading : ModelListUiState

    data class Loaded(val models: List<String>) : ModelListUiState

    /** The server has no model listing, so the ID has to be typed. */
    data object Unsupported : ModelListUiState

    /** The draft has problems, so no request was made. */
    data object Invalid : ModelListUiState

    data class Failed(val error: LlmError) : ModelListUiState
}

/**
 * The credential field. The stored secret is never loaded: [state] only says whether one exists, and
 * [input] holds a new one the user typed.
 */
data class CredentialUiState(
    val state: CredentialState = CredentialState.NONE,
    val input: String = "",
    val replacing: Boolean = false,
    val clearOnSave: Boolean = false,
) {
    // The typed key lives in a plain String the text field binds to, so keep it out of anything that prints the state.
    override fun toString(): String =
        "CredentialUiState(state=$state, input=${if (input.isEmpty()) "" else "****"}, replacing=$replacing, clearOnSave=$clearOnSave)"
}

/** What the screen should do once the ViewModel is done with it. */
sealed interface EditorExit {
    data object Back : EditorExit

    data class OpenProfile(val profileId: String) : EditorExit
}

enum class EditorPhase { LOADING, READY, NOT_FOUND }

data class ProviderEditorUiState(
    val phase: EditorPhase = EditorPhase.LOADING,
    val isNew: Boolean = false,
    val isBuiltIn: Boolean = false,
    val cleartextAvailable: Boolean = false,
    val providerType: LlmProviderName = LlmProviderName.GEMINI,
    val form: ProviderForm = ProviderForm(),
    val credential: CredentialUiState = CredentialUiState(),
    val problems: List<ProfileProblem> = emptyList(),
    val formErrors: Set<FormField> = emptySet(),
    val canSave: Boolean = false,
    val isSaving: Boolean = false,
    val connectionTest: ConnectionTestUiState = ConnectionTestUiState.Idle,
    val modelList: ModelListUiState = ModelListUiState.Idle,
    val revealApiKey: Boolean = false,
    val revealedHeaders: Set<Long> = emptySet(),
    val exit: EditorExit? = null,
)
