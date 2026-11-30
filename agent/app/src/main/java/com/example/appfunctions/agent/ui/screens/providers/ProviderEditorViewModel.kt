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

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.providers.DiagnosticScope
import com.example.appfunctions.agent.domain.providers.DiagnosticsOutcome
import com.example.appfunctions.agent.domain.providers.ManageProviderProfilesUseCase
import com.example.appfunctions.agent.domain.providers.ModelListOutcome
import com.example.appfunctions.agent.domain.providers.RunConnectionDiagnosticsUseCase
import com.example.appfunctions.agent.domain.providers.ValidateProviderProfileUseCase
import com.example.appfunctions.agent.llm.configuration.ProfileProblem
import com.example.appfunctions.agent.llm.configuration.ProfileValidation
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.Secret
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Edits one provider profile, or a new one, until the user saves. Nothing is persisted before
 * [save]; the arguments in [SavedStateHandle] only say which profile to open.
 */
@HiltViewModel
class ProviderEditorViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val manageProfiles: ManageProviderProfilesUseCase,
        private val validateProfile: ValidateProviderProfileUseCase,
        private val diagnostics: RunConnectionDiagnosticsUseCase,
    ) : ViewModel() {
        private val profileId: String? = savedStateHandle[ARG_PROFILE_ID]
        private val newType: LlmProviderName? =
            savedStateHandle.get<String>(ARG_NEW_TYPE)?.let { name -> LlmProviderName.entries.find { it.name == name } }

        private val _uiState = MutableStateFlow(ProviderEditorUiState())
        val uiState: StateFlow<ProviderEditorUiState> = _uiState.asStateFlow()

        private var base: ProviderProfile? = null
        private var validationJob: Job? = null
        private var testJob: Job? = null
        private var modelsJob: Job? = null

        init {
            viewModelScope.launch { load() }
        }

        private suspend fun load() {
            val isNew = profileId == null
            val profile =
                if (profileId != null) {
                    manageProfiles.get(profileId)
                } else {
                    newType?.let { manageProfiles.newDraft(it) }
                }
            if (profile == null) {
                _uiState.update { it.copy(phase = EditorPhase.NOT_FOUND) }
                return
            }
            base = profile
            _uiState.update {
                it.copy(
                    phase = EditorPhase.READY,
                    isNew = isNew,
                    isBuiltIn = profile.isBuiltIn,
                    cleartextAvailable = manageProfiles.cleartextAvailable,
                    providerType = profile.providerType,
                    form = profile.toForm(manageProfiles.storedSecretHeaders(profile)),
                    credential = CredentialUiState(state = manageProfiles.credentialState(profile)),
                )
            }
            revalidate()
        }

        fun onFormChange(form: ProviderForm) {
            discardConnectionTest()
            if (form.serverIdentity() != _uiState.value.form.serverIdentity()) discardModelList()
            val rowKeys = form.headers.map { it.key }.toSet()
            _uiState.update { it.copy(form = form, revealedHeaders = it.revealedHeaders.intersect(rowKeys)) }
            revalidate()
        }

        fun onToggleRevealApiKey() {
            _uiState.update { it.copy(revealApiKey = !it.revealApiKey) }
        }

        fun onToggleRevealHeader(key: Long) {
            _uiState.update {
                it.copy(
                    revealedHeaders = if (key in it.revealedHeaders) it.revealedHeaders - key else it.revealedHeaders + key,
                )
            }
        }

        /** Masks everything again; the screen calls this when it leaves the foreground. */
        fun onHideSecrets() {
            _uiState.update { it.copy(revealApiKey = false, revealedHeaders = emptySet()) }
        }

        fun onCredentialInput(input: String) {
            discardConnectionTest()
            discardModelList()
            _uiState.update { it.copy(credential = it.credential.copy(input = input, clearOnSave = false)) }
            revalidate()
        }

        fun onReplaceCredential() {
            _uiState.update { it.copy(credential = it.credential.copy(replacing = true, clearOnSave = false)) }
        }

        fun onClearCredential() {
            discardConnectionTest()
            discardModelList()
            _uiState.update { it.copy(credential = it.credential.copy(input = "", replacing = false, clearOnSave = true)) }
            revalidate()
        }

        fun onKeepCredential() {
            discardConnectionTest()
            discardModelList()
            _uiState.update { it.copy(credential = it.credential.copy(input = "", replacing = false, clearOnSave = false)) }
            revalidate()
        }

        fun save() {
            val profile = base ?: return
            if (_uiState.value.isSaving) return
            _uiState.update { it.copy(isSaving = true) }
            viewModelScope.launch {
                // Checked again against the latest text, since the last validation may still be running.
                val state = _uiState.value
                val parsed = state.form.toProfile(profile)
                val problems = problemsOf(state, parsed)
                if (problems.isNotEmpty() || parsed.errors.isNotEmpty()) {
                    _uiState.update { it.copy(isSaving = false, problems = problems, formErrors = parsed.errors, canSave = false) }
                    return@launch
                }
                withContext(NonCancellable) {
                    manageProfiles.save(
                        parsed.profile,
                        newSecret = typedSecret(state),
                        clearCredential = state.credential.clearOnSave,
                        headerSecrets = state.form.headerSecretEdits(),
                    )
                }
                _uiState.update { it.copy(isSaving = false, revealApiKey = false, revealedHeaders = emptySet(), exit = EditorExit.Back) }
            }
        }

        fun runDiagnostics(scope: DiagnosticScope) {
            val state = _uiState.value
            val parsed = base?.let { state.form.toProfile(it) } ?: return
            if (parsed.errors.isNotEmpty()) {
                _uiState.update { it.copy(connectionTest = ConnectionTestUiState.Invalid) }
                return
            }
            testJob?.cancel()
            testJob =
                viewModelScope.launch {
                    _uiState.update { it.copy(connectionTest = ConnectionTestUiState.Running(scope)) }
                    val result =
                        when (val outcome = diagnostics(parsed.profile, typedSecret(state), state.form.headerSecretEdits(), scope)) {
                            is DiagnosticsOutcome.Completed -> ConnectionTestUiState.Done(outcome.report)
                            is DiagnosticsOutcome.Invalid -> ConnectionTestUiState.Invalid
                        }
                    _uiState.update { it.copy(connectionTest = result) }
                }
        }

        /** Asks the server for its models; only ever started by the person, since it makes a request. */
        fun loadModels() {
            val state = _uiState.value
            val parsed = base?.let { state.form.toProfile(it) } ?: return
            if (parsed.errors.isNotEmpty()) {
                _uiState.update { it.copy(modelList = ModelListUiState.Invalid) }
                return
            }
            modelsJob?.cancel()
            modelsJob =
                viewModelScope.launch {
                    _uiState.update { it.copy(modelList = ModelListUiState.Loading) }
                    val result =
                        when (val outcome = manageProfiles.listModels(parsed.profile, typedSecret(state), state.form.headerSecretEdits())) {
                            is ModelListOutcome.Loaded -> ModelListUiState.Loaded(outcome.models)
                            ModelListOutcome.Unsupported -> ModelListUiState.Unsupported
                            is ModelListOutcome.Invalid -> ModelListUiState.Invalid
                            is ModelListOutcome.Failed -> ModelListUiState.Failed(outcome.error)
                        }
                    _uiState.update { it.copy(modelList = result) }
                }
        }

        /** Copies the saved settings into a new profile, without its credential, and opens it. */
        fun duplicate() {
            val source = base?.takeUnless { _uiState.value.isNew } ?: return
            viewModelScope.launch {
                manageProfiles.duplicate(source.id)?.let { copy -> _uiState.update { it.copy(exit = EditorExit.OpenProfile(copy.id)) } }
            }
        }

        fun delete() {
            val target = base?.takeUnless { _uiState.value.isNew || it.isBuiltIn } ?: return
            viewModelScope.launch {
                if (manageProfiles.delete(target.id)) _uiState.update { it.copy(exit = EditorExit.Back) }
            }
        }

        fun onExitHandled() {
            _uiState.update { it.copy(exit = null) }
        }

        /** A result, or one still on its way, belongs to the form as it was tested, so an edit drops both. */
        private fun discardConnectionTest() {
            testJob?.cancel()
            _uiState.update { it.copy(connectionTest = ConnectionTestUiState.Idle) }
        }

        /** A model list belongs to the server and credential it was asked of, so a change to either drops it. */
        private fun discardModelList() {
            modelsJob?.cancel()
            _uiState.update { it.copy(modelList = ModelListUiState.Idle) }
        }

        private fun typedSecret(state: ProviderEditorUiState): Secret? =
            state.credential.input.trim().takeIf { it.isNotEmpty() }?.let(::Secret)

        private suspend fun problemsOf(
            state: ProviderEditorUiState,
            parsed: ParsedForm,
        ): List<ProfileProblem> {
            val validation =
                validateProfile(
                    parsed.profile,
                    hasNewCredential = typedSecret(state) != null,
                    clearCredential = state.credential.clearOnSave,
                    missingSecretHeaders = state.form.missingSecretHeaders(),
                )
            return (validation as? ProfileValidation.Invalid)?.problems.orEmpty() + state.form.secretHeaderValueProblems()
        }

        /** Recomputes what is wrong with the form; the text itself is already in the state, so typing never waits on this. */
        private fun revalidate() {
            val profile = base ?: return
            validationJob?.cancel()
            validationJob =
                viewModelScope.launch {
                    val state = _uiState.value
                    val parsed = state.form.toProfile(profile)
                    val problems = problemsOf(state, parsed)
                    _uiState.update {
                        it.copy(problems = problems, formErrors = parsed.errors, canSave = problems.isEmpty() && parsed.errors.isEmpty())
                    }
                }
        }

        companion object {
            const val ARG_PROFILE_ID = "profileId"
            const val ARG_NEW_TYPE = "type"
        }
    }
