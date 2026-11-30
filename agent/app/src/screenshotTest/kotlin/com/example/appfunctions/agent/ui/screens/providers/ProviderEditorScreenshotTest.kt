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

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.providers.CredentialState
import com.example.appfunctions.agent.domain.providers.DiagnosticFinding
import com.example.appfunctions.agent.domain.providers.DiagnosticScope
import com.example.appfunctions.agent.domain.providers.DiagnosticStatus
import com.example.appfunctions.agent.domain.providers.DiagnosticStep
import com.example.appfunctions.agent.domain.providers.DiagnosticsReport
import com.example.appfunctions.agent.domain.providers.ObservedFacts
import com.example.appfunctions.agent.domain.providers.StepResult
import com.example.appfunctions.agent.domain.tools.ToolNamingPolicy
import com.example.appfunctions.agent.llm.configuration.ProfileProblem
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ReasoningEffortSetting
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.NetworkFailureKind
import com.example.appfunctions.agent.llm.core.OutputLimit
import com.example.appfunctions.agent.llm.core.ProviderCapabilities
import com.example.appfunctions.agent.llm.core.SUPPORTED
import com.example.appfunctions.agent.llm.core.Support
import com.example.appfunctions.agent.llm.core.TokenUsage
import com.example.appfunctions.agent.security.BaseUrlValidator
import com.example.appfunctions.agent.ui.theme.AppFunctionsAgentTheme

private val previewLocal =
    ProviderProfile(
        id = "local",
        displayName = "Local Ollama",
        providerType = LlmProviderName.OPENAI_COMPATIBLE,
        baseUrl = "http://10.0.2.2:11434/v1",
        modelId = "llama3.2",
        temperature = 0.7,
        customHeaders = mapOf("X-Org" to "acme"),
        secretHeaderNames = setOf("X-Api-Key", "X-Tenant"),
    )

@Composable
private fun Editor(
    state: ProviderEditorUiState,
    darkTheme: Boolean = false,
    advancedExpanded: Boolean = false,
) {
    AppFunctionsAgentTheme(darkTheme = darkTheme) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            ProviderEditorContent(
                state = state,
                actions = ProviderEditorActions(),
                onBack = {},
                advancedInitiallyExpanded = advancedExpanded,
            )
        }
    }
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
            .copy(connectionTest = ConnectionTestUiState.Done(previewReport)),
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
            headers = listOf(HeaderRow(key = 1, name = "Authorization", value = "Bearer abc")),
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

private val previewSecretRows =
    listOf(
        HeaderRow(key = 1, name = "X-Org", value = "acme"),
        // A stored value is never loaded, so the row only says one exists.
        HeaderRow(key = 2, name = "X-Api-Key", secret = true, storedAs = "X-Api-Key"),
        HeaderRow(key = 3, name = "X-Tenant", value = "placeholder", secret = true),
        HeaderRow(key = 4, name = "X-Old", secret = true, storedAs = "X-Old", cleared = true),
    )

private fun secretsState() =
    readyState(previewLocal, CredentialUiState(state = CredentialState.STORED, input = "placeholder", replacing = true))
        .copy(
            form = previewLocal.toForm().copy(headers = previewSecretRows),
            modelList = ModelListUiState.Loaded(listOf("llama3.2", "llama3.1:8b", "qwen2.5-coder")),
        )

/** Screenshot test for [ProviderEditorContent] in dark mode, with its fields masked. */
@PreviewTest
@Preview(showBackground = true, heightDp = 2300, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun ProviderEditorDarkScreenshotPreview() {
    Editor(secretsState(), darkTheme = true)
}

@Composable
private fun HeaderRows(darkTheme: Boolean) {
    AppFunctionsAgentTheme(darkTheme = darkTheme) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(modifier = Modifier.padding(16.dp)) {
                HeaderRowsEditor(
                    rows = previewSecretRows,
                    revealed = emptySet(),
                    errors = emptyList(),
                    actions = HeaderRowsActions(onChange = {}, onToggleReveal = {}),
                )
            }
        }
    }
}

/** Screenshot test for the custom header rows: a plain header, a stored secret, a typed (masked) secret and one cleared. */
@PreviewTest
@Preview(showBackground = true, heightDp = 950)
@Composable
fun ProviderEditorHeaderRowsScreenshotPreview() {
    HeaderRows(darkTheme = false)
}

/** Screenshot test for the custom header rows in dark mode. */
@PreviewTest
@Preview(showBackground = true, heightDp = 950, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun ProviderEditorHeaderRowsDarkScreenshotPreview() {
    HeaderRows(darkTheme = true)
}

private val previewReport =
    DiagnosticsReport(
        scope = DiagnosticScope.FULL,
        model = "llama3.2",
        steps =
            listOf(
                StepResult(DiagnosticStep.REACHABILITY, DiagnosticStatus.PASSED, 112),
                StepResult(DiagnosticStep.AUTHENTICATION, DiagnosticStatus.PASSED, 112),
                StepResult(DiagnosticStep.MODEL, DiagnosticStatus.WARNING, finding = DiagnosticFinding.ModelNotListed("llama3.2")),
                StepResult(DiagnosticStep.COMPLETION, DiagnosticStatus.PASSED, 842, DiagnosticFinding.NoTextInReply),
                StepResult(
                    DiagnosticStep.TOOL_CALLING,
                    DiagnosticStatus.FAILED,
                    finding = DiagnosticFinding.Failed(LlmError.RateLimited("slow down", quotaExhausted = true)),
                ),
            ),
        expectedCapabilities =
            ProviderCapabilities(
                toolCalling = SUPPORTED,
                multipleToolCalls = SUPPORTED,
                parallelToolCalls = SUPPORTED,
                streaming = SUPPORTED,
                reasoningEffort = Support.Unsupported("no"),
                modelDiscovery = SUPPORTED,
                outputLimit = Support.Supported(OutputLimit("max_tokens")),
                imagesInToolResults = Support.Unsupported("no"),
                toolNaming = ToolNamingPolicy.OPENAI_COMPATIBLE,
                strictToolSchemas = Support.Unsupported("no"),
                contextWindowTokens = 128_000,
            ),
        observed = ObservedFacts(listedModelCount = 12, usage = TokenUsage(14, 3, 17), toolCallSeen = false),
    )

private val previewUnreachable =
    DiagnosticsReport(
        scope = DiagnosticScope.CHECK,
        model = "llama3.2",
        steps =
            listOf(
                StepResult(
                    DiagnosticStep.REACHABILITY,
                    DiagnosticStatus.FAILED,
                    finding = DiagnosticFinding.Failed(LlmError.Network("no route", kind = NetworkFailureKind.CONNECT)),
                ),
                StepResult(DiagnosticStep.AUTHENTICATION, DiagnosticStatus.SKIPPED, finding = DiagnosticFinding.EarlierStepFailed),
                StepResult(DiagnosticStep.MODEL, DiagnosticStatus.SKIPPED, finding = DiagnosticFinding.EarlierStepFailed),
                StepResult(DiagnosticStep.COMPLETION, DiagnosticStatus.SKIPPED, finding = DiagnosticFinding.EarlierStepFailed),
                StepResult(DiagnosticStep.TOOL_CALLING, DiagnosticStatus.SKIPPED, finding = DiagnosticFinding.EarlierStepFailed),
            ),
        expectedCapabilities = null,
        observed = ObservedFacts(),
    )

@Composable
private fun Diagnostics(
    test: ConnectionTestUiState,
    darkTheme: Boolean,
) {
    AppFunctionsAgentTheme(darkTheme = darkTheme) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) { DiagnosticsSection(test = test, onRun = {}) }
        }
    }
}

/** Screenshot test for the connection test results with a pass, a warning and a failure, and the capabilities panel. */
@PreviewTest
@Preview(showBackground = true, heightDp = 1500)
@Composable
fun ProviderEditorDiagnosticsScreenshotPreview() {
    Diagnostics(ConnectionTestUiState.Done(previewReport), darkTheme = false)
}

/** Screenshot test for the connection test results in dark mode. */
@PreviewTest
@Preview(showBackground = true, heightDp = 1500, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun ProviderEditorDiagnosticsDarkScreenshotPreview() {
    Diagnostics(ConnectionTestUiState.Done(previewReport), darkTheme = true)
}

/** Screenshot test for a connection test that stopped at an unreachable server, with the rest skipped. */
@PreviewTest
@Preview(showBackground = true, heightDp = 900)
@Composable
fun ProviderEditorDiagnosticsUnreachableScreenshotPreview() {
    Diagnostics(ConnectionTestUiState.Done(previewUnreachable), darkTheme = false)
}

/** Screenshot test for a full test in progress. */
@PreviewTest
@Preview(showBackground = true, heightDp = 400)
@Composable
fun ProviderEditorDiagnosticsRunningScreenshotPreview() {
    Diagnostics(ConnectionTestUiState.Running(DiagnosticScope.FULL), darkTheme = false)
}
