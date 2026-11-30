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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.security.BaseUrlValidator

/** What the OpenAI-compatible section of the Settings screen shows and edits. */
data class OpenAiFormState(
    val baseUrl: TextFieldState,
    val apiKey: TextFieldState,
    val defaultModel: TextFieldState,
    val baseUrlProblem: BaseUrlValidator.Problem?,
    val connectionTest: ConnectionTestUiState,
    val onTestConnection: () -> Unit,
)

@Composable
fun OpenAiSettingsSection(
    form: OpenAiFormState,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            text = stringResource(id = R.string.settings_openai_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
        )
        Text(
            text = stringResource(id = R.string.settings_openai_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        SettingsTextField(
            state = form.baseUrl,
            label = stringResource(id = R.string.settings_openai_base_url),
            error = form.baseUrlProblem?.let { stringResource(id = it.messageRes()) },
        )
        SettingsTextField(
            state = form.apiKey,
            label = stringResource(id = R.string.settings_openai_api_key),
            secret = true,
        )
        SettingsTextField(
            state = form.defaultModel,
            label = stringResource(id = R.string.settings_openai_default_model),
        )
        Button(
            onClick = form.onTestConnection,
            enabled = form.baseUrlProblem == null && form.connectionTest != ConnectionTestUiState.Testing,
            modifier = Modifier.padding(top = 8.dp),
        ) {
            Text(
                text =
                    stringResource(
                        id =
                            if (form.connectionTest == ConnectionTestUiState.Testing) {
                                R.string.settings_openai_testing
                            } else {
                                R.string.settings_openai_test_connection
                            },
                    ),
            )
        }
        ConnectionTestStatus(form.connectionTest)
    }
}

@Composable
private fun ConnectionTestStatus(state: ConnectionTestUiState) {
    val text =
        when (state) {
            ConnectionTestUiState.Idle, ConnectionTestUiState.Testing -> return
            is ConnectionTestUiState.Success -> stringResource(R.string.settings_openai_test_success, state.latencyMillis)
            is ConnectionTestUiState.Failure ->
                stringResource(
                    R.string.settings_openai_test_failure,
                    when (val reason = state.reason) {
                        FailureReason.MissingApiKey -> stringResource(R.string.settings_openai_missing_key)
                        is FailureReason.InvalidUrl -> stringResource(reason.problem.messageRes())
                        is FailureReason.Error -> reason.message
                    },
                )
        }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color =
            if (state is ConnectionTestUiState.Failure) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun SettingsTextField(
    state: TextFieldState,
    label: String,
    error: String? = null,
    secret: Boolean = false,
) {
    OutlinedTextField(
        value = state.text.toString(),
        onValueChange = { state.setTextAndPlaceCursorAtEnd(it) },
        label = { Text(label) },
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        shape = CircleShape,
        colors =
            OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceBright,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceBright,
            ),
    )
}

private fun BaseUrlValidator.Problem.messageRes(): Int =
    when (this) {
        BaseUrlValidator.Problem.BLANK -> R.string.settings_openai_url_blank
        BaseUrlValidator.Problem.MALFORMED -> R.string.settings_openai_url_malformed
        BaseUrlValidator.Problem.UNSUPPORTED_SCHEME -> R.string.settings_openai_url_scheme
        BaseUrlValidator.Problem.MISSING_HOST -> R.string.settings_openai_url_host
        BaseUrlValidator.Problem.HAS_USER_INFO -> R.string.settings_openai_url_user_info
        BaseUrlValidator.Problem.CLEARTEXT_NOT_ALLOWED -> R.string.settings_openai_url_cleartext
    }
