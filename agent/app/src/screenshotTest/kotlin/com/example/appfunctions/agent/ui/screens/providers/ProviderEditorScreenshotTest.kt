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

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.providers.CredentialState
import com.example.appfunctions.agent.llm.configuration.ProfileProblem
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ReasoningEffortSetting
import com.example.appfunctions.agent.security.BaseUrlValidator

private val previewLocal =
    ProviderProfile(
        id = "local",
        displayName = "Local Ollama",
        providerType = LlmProviderName.OPENAI_COMPATIBLE,
        baseUrl = "http://10.0.2.2:11434/v1",
        modelId = "llama3.2",
        temperature = 0.7,
        customHeaders = mapOf("X-Org" to "acme"),
    )

@Composable
private fun Editor(state: ProviderEditorUiState) {
    ProviderEditorContent(state = state, actions = ProviderEditorActions(), onBack = {})
}

private fun readyState(
    profile: ProviderProfile,
    credential: CredentialUiState,
    isNew: Boolean = false,
) = ProviderEditorUiState(
    phase = EditorPhase.READY,
    isNew = isNew,
    isBuiltIn = profile.isBuiltIn,
    providerType = profile.providerType,
    form = profile.toForm(),
    credential = credential,
    canSave = true,
)

/** Screenshot test for [ProviderEditorContent] on a saved OpenAI-compatible profile that has a credential. */
@PreviewTest
@Preview(showBackground = true, heightDp = 2300)
@Composable
fun ProviderEditorStoredCredentialScreenshotPreview() {
    Editor(
        readyState(previewLocal, CredentialUiState(state = CredentialState.STORED))
            .copy(connectionTest = ConnectionTestUiState.Success(87)),
    )
}

/** Screenshot test for [ProviderEditorContent] showing validation problems next to their fields. */
@PreviewTest
@Preview(showBackground = true, heightDp = 2300)
@Composable
fun ProviderEditorInvalidScreenshotPreview() {
    val form =
        previewLocal.toForm().copy(
            displayName = "",
            baseUrl = "http://example.com/v1",
            temperature = "5",
            topP = "high",
            reasoningEffort = ReasoningEffortSetting.HIGH,
            customHeaders = "Authorization: Bearer abc",
        )
    Editor(
        readyState(previewLocal, CredentialUiState()).copy(
            form = form,
            problems =
                listOf(
                    ProfileProblem.BlankName,
                    ProfileProblem.BaseUrl(BaseUrlValidator.Problem.CLEARTEXT_NOT_ALLOWED),
                    ProfileProblem.TemperatureOutOfRange,
                    ProfileProblem.ReservedHeaderName("Authorization"),
                ),
            formErrors = setOf(FormField.TOP_P),
            canSave = false,
            connectionTest = ConnectionTestUiState.Invalid,
        ),
    )
}

/** Screenshot test for [ProviderEditorContent] on a new Gemini profile that still needs its key. */
@PreviewTest
@Preview(showBackground = true, heightDp = 1100)
@Composable
fun ProviderEditorNewGeminiScreenshotPreview() {
    val draft = ProviderProfile(id = "new", displayName = "Gemini 2", providerType = LlmProviderName.GEMINI)
    Editor(
        readyState(draft, CredentialUiState(), isNew = true).copy(
            problems = listOf(ProfileProblem.MissingCredential),
            canSave = false,
        ),
    )
}

/** Screenshot test for [ProviderEditorContent] on the built-in Gemini profile whose credential will be cleared. */
@PreviewTest
@Preview(showBackground = true, heightDp = 1100)
@Composable
fun ProviderEditorBuiltInClearingCredentialScreenshotPreview() {
    Editor(
        readyState(
            ProviderProfile.defaultGemini(),
            CredentialUiState(state = CredentialState.STORED, clearOnSave = true),
        ).copy(
            problems = listOf(ProfileProblem.MissingCredential),
            canSave = false,
        ),
    )
}
