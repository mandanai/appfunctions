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

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.providers.CredentialState
import com.example.appfunctions.agent.domain.providers.DiagnosticScope
import com.example.appfunctions.agent.llm.configuration.ProfileProblem
import com.example.appfunctions.agent.llm.configuration.ReasoningEffortSetting
import com.example.appfunctions.agent.llm.configuration.TokenLimitParameter
import com.example.appfunctions.agent.llm.configuration.ToolCallingSettings
import com.example.appfunctions.agent.security.BaseUrlValidator

/** The user's actions on the editor, so the content composable can be previewed and tested without a ViewModel. */
data class ProviderEditorActions(
    val onFormChange: (ProviderForm) -> Unit = {},
    val onCredentialInput: (String) -> Unit = {},
    val onReplaceCredential: () -> Unit = {},
    val onClearCredential: () -> Unit = {},
    val onKeepCredential: () -> Unit = {},
    val onToggleRevealApiKey: () -> Unit = {},
    val onToggleRevealHeader: (Long) -> Unit = {},
    val onLoadModels: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onRunDiagnostics: (DiagnosticScope) -> Unit = {},
    val onDuplicate: () -> Unit = {},
    val onDelete: () -> Unit = {},
)

@Composable
fun ProviderEditorScreen(
    onClose: () -> Unit,
    onOpenProfile: (String) -> Unit,
    viewModel: ProviderEditorViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(state.exit) {
        when (val exit = state.exit) {
            null -> return@LaunchedEffect
            EditorExit.Back -> onClose()
            is EditorExit.OpenProfile -> onOpenProfile(exit.profileId)
        }
        viewModel.onExitHandled()
    }
    HideFromScreenCapture()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onHideSecrets() }
    ProviderEditorContent(
        state = state,
        actions =
            ProviderEditorActions(
                onFormChange = viewModel::onFormChange,
                onCredentialInput = viewModel::onCredentialInput,
                onReplaceCredential = viewModel::onReplaceCredential,
                onClearCredential = viewModel::onClearCredential,
                onKeepCredential = viewModel::onKeepCredential,
                onToggleRevealApiKey = viewModel::onToggleRevealApiKey,
                onToggleRevealHeader = viewModel::onToggleRevealHeader,
                onLoadModels = viewModel::loadModels,
                onSave = viewModel::save,
                onRunDiagnostics = viewModel::runDiagnostics,
                onDuplicate = viewModel::duplicate,
                onDelete = viewModel::delete,
            ),
        onBack = onClose,
    )
}

/** Keeps the editor out of screenshots, screen recordings and the recents thumbnail while it is shown. */
@Composable
private fun HideFromScreenCapture() {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        val alreadySecure = window != null && (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (!alreadySecure) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (!alreadySecure) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

@Composable
fun ProviderEditorContent(
    state: ProviderEditorUiState,
    actions: ProviderEditorActions,
    onBack: () -> Unit,
    advancedInitiallyExpanded: Boolean = false,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Unspecified,
        topBar = {
            Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.provider_editor_back))
                }
                Text(
                    text = stringResource(if (state.isNew) R.string.provider_editor_title_new else R.string.provider_editor_title_edit),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
            }
        },
        bottomBar = {
            if (state.phase == EditorPhase.READY) {
                Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                    Button(
                        onClick = actions.onSave,
                        enabled = state.canSave && !state.isSaving,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    ) { Text(stringResource(R.string.provider_editor_save)) }
                }
            }
        },
    ) { padding ->
        when (state.phase) {
            EditorPhase.LOADING ->
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            EditorPhase.NOT_FOUND ->
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.provider_editor_not_found), style = MaterialTheme.typography.bodyLarge)
                }
            EditorPhase.READY ->
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .imePadding()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                ) { EditorSections(state, actions, advancedInitiallyExpanded) }
        }
    }
}

@Composable
private fun EditorSections(
    state: ProviderEditorUiState,
    actions: ProviderEditorActions,
    advancedInitiallyExpanded: Boolean,
) {
    val form = state.form
    val openAi = state.providerType == LlmProviderName.OPENAI_COMPATIBLE
    val errors = EditorErrors(state)

    fun update(transform: ProviderForm.() -> ProviderForm) = actions.onFormChange(form.transform())

    SectionTitle(R.string.provider_section_general)
    EditorTextField(form.displayName, { update { copy(displayName = it) } }, R.string.provider_field_name, errors.of(ProblemTarget.NAME))
    ProviderTypeRow(state.providerType)
    if (openAi) {
        EditorTextField(
            form.baseUrl,
            { update { copy(baseUrl = it) } },
            R.string.provider_field_base_url,
            errors.of(ProblemTarget.BASE_URL),
            KeyboardType.Uri,
        )
    }
    ModelField(
        value = form.modelId,
        onValueChange = { update { copy(modelId = it) } },
        modelList = state.modelList,
        onLoadModels = actions.onLoadModels,
        showLoadButton = true,
    )

    val sendsCredential = !openAi || form.authStyle != AuthStyle.NONE
    SectionTitle(R.string.provider_section_credential)
    if (sendsCredential) {
        CredentialSection(state, requiredKey = true, errors = errors.of(ProblemTarget.CREDENTIAL), actions = actions)
    } else {
        StatusText(R.string.provider_auth_none_description)
    }
    if (openAi) {
        OptionDropdown(
            label = stringResource(R.string.provider_auth_style),
            selected = form.authStyle,
            options = AuthStyle.entries,
            labelOf = { stringResource(it.labelRes()) },
            onSelected = { update { copy(authStyle = it) } },
        )
        if (form.authStyle == AuthStyle.NAMED_HEADER || form.authStyle == AuthStyle.CUSTOM_HEADER) {
            EditorTextField(
                form.authHeaderName,
                { update { copy(authHeaderName = it) } },
                R.string.provider_auth_header_name,
                errors.of(ProblemTarget.AUTH_HEADER),
            )
        }
        if (form.authStyle == AuthStyle.CUSTOM_HEADER) {
            EditorTextField(form.authValuePrefix, { update { copy(authValuePrefix = it) } }, R.string.provider_auth_value_prefix)
        }
        GenerationSection(form, errors, ::update)
    }

    SectionTitle(R.string.provider_section_connection)
    ConnectionSection(form, errors, openAi, ::update)

    SectionTitle(R.string.provider_section_tools)
    SwitchRow(R.string.provider_tool_calling, R.string.provider_tool_calling_description, form.toolCallingEnabled) {
        update { copy(toolCallingEnabled = it) }
    }
    if (form.toolCallingEnabled) {
        ToolBudgetFields(form, errors, ::update)
    }
    if (openAi && form.toolCallingEnabled) {
        SwitchRow(R.string.provider_strict_schemas, R.string.provider_strict_schemas_description, form.strictToolSchemas) {
            update { copy(strictToolSchemas = it) }
        }
        SwitchRow(R.string.provider_send_tool_choice, R.string.provider_send_tool_choice_description, form.sendToolChoice) {
            update { copy(sendToolChoice = it) }
        }
        OptionDropdown(
            label = stringResource(R.string.provider_parallel_tool_calls),
            selected = form.parallelToolCalls,
            options = ParallelToolCallsSetting.entries,
            labelOf = { stringResource(it.labelRes()) },
            onSelected = { update { copy(parallelToolCalls = it) } },
        )
    }

    AdvancedHttpSection(state, errors, actions, advancedInitiallyExpanded, ::update)

    DiagnosticsSection(state.connectionTest, actions.onRunDiagnostics)
    ProfileActions(state, actions)
}

@Composable
private fun GenerationSection(
    form: ProviderForm,
    errors: EditorErrors,
    update: (ProviderForm.() -> ProviderForm) -> Unit,
) {
    SectionTitle(R.string.provider_section_generation)
    OptionDropdown(
        label = stringResource(R.string.provider_reasoning_effort),
        selected = form.reasoningEffort,
        options = ReasoningEffortSetting.entries,
        labelOf = { stringResource(it.labelRes()) },
        onSelected = { update { copy(reasoningEffort = it) } },
    )
    EditorTextField(
        form.temperature,
        { update { copy(temperature = it) } },
        R.string.provider_temperature,
        errors.of(ProblemTarget.TEMPERATURE, FormField.TEMPERATURE, R.string.provider_problem_number),
        KeyboardType.Decimal,
    )
    EditorTextField(
        form.topP,
        { update { copy(topP = it) } },
        R.string.provider_top_p,
        errors.of(ProblemTarget.TOP_P, FormField.TOP_P, R.string.provider_problem_number),
        KeyboardType.Decimal,
    )
    EditorTextField(
        form.maxOutputTokens,
        { update { copy(maxOutputTokens = it) } },
        R.string.provider_max_output_tokens,
        errors.of(ProblemTarget.MAX_TOKENS, FormField.MAX_OUTPUT_TOKENS, R.string.provider_problem_whole_number),
        KeyboardType.Number,
    )
    OptionDropdown(
        label = stringResource(R.string.provider_token_limit_parameter),
        selected = form.tokenLimitParameter,
        options = TokenLimitParameter.entries,
        labelOf = { stringResource(it.labelRes()) },
        onSelected = { update { copy(tokenLimitParameter = it) } },
    )
}

@Composable
private fun ToolBudgetFields(
    form: ProviderForm,
    errors: EditorErrors,
    update: (ProviderForm.() -> ProviderForm) -> Unit,
) {
    val wholeNumber = R.string.provider_problem_whole_number
    EditorTextField(
        form.maxTools,
        { update { copy(maxTools = it) } },
        R.string.provider_max_tools,
        errors.of(ProblemTarget.MAX_TOOLS, FormField.MAX_TOOLS, wholeNumber),
        KeyboardType.Number,
    )
    EditorTextField(
        form.maxToolMetadataChars,
        { update { copy(maxToolMetadataChars = it) } },
        R.string.provider_max_tool_metadata_chars,
        errors.of(ProblemTarget.MAX_TOOL_METADATA_CHARS, FormField.MAX_TOOL_METADATA_CHARS, wholeNumber),
        KeyboardType.Number,
    )
}

@Composable
private fun ConnectionSection(
    form: ProviderForm,
    errors: EditorErrors,
    openAi: Boolean,
    update: (ProviderForm.() -> ProviderForm) -> Unit,
) {
    EditorTextField(
        form.contextWindow,
        { update { copy(contextWindow = it) } },
        R.string.provider_context_window,
        errors.of(ProblemTarget.CONTEXT_WINDOW, FormField.CONTEXT_WINDOW, R.string.provider_problem_whole_number),
        KeyboardType.Number,
    )
    EditorTextField(
        form.contextBudget,
        { update { copy(contextBudget = it) } },
        R.string.provider_context_budget,
        errors.of(ProblemTarget.CONTEXT_BUDGET, FormField.CONTEXT_BUDGET, R.string.provider_problem_whole_number),
        KeyboardType.Number,
    )
    if (openAi) {
        SwitchRow(R.string.provider_streaming, R.string.provider_streaming_description, form.streaming) { update { copy(streaming = it) } }
    }
}

/** Timeouts and the request details most profiles never touch, folded away unless they hold a problem. */
@Composable
private fun AdvancedHttpSection(
    state: ProviderEditorUiState,
    errors: EditorErrors,
    actions: ProviderEditorActions,
    initiallyExpanded: Boolean,
    update: (ProviderForm.() -> ProviderForm) -> Unit,
) {
    val form = state.form
    val openAi = state.providerType == LlmProviderName.OPENAI_COMPATIBLE
    val wholeNumber = R.string.provider_problem_whole_number
    val timeoutErrors =
        listOf(FormField.CONNECT_TIMEOUT, FormField.READ_TIMEOUT, FormField.REQUEST_TIMEOUT).any { it in state.formErrors } ||
            state.problems.any {
                it.target(
                    form,
                ) in setOf(ProblemTarget.TIMEOUTS, ProblemTarget.CUSTOM_HEADERS, ProblemTarget.EXTRA_BODY)
            } ||
            FormField.CUSTOM_HEADERS in state.formErrors ||
            FormField.EXTRA_BODY in state.formErrors
    var expandedByUser by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val expanded = expandedByUser || timeoutErrors

    val stateText = stringResource(if (expanded) R.string.state_expanded else R.string.state_collapsed)
    ListItem(
        headlineContent = { Text(stringResource(R.string.provider_advanced_http), style = MaterialTheme.typography.titleMedium) },
        supportingContent = {
            Text(
                text = stringResource(R.string.provider_advanced_http_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = { Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier =
            Modifier
                .padding(top = 12.dp)
                .semantics { stateDescription = stateText }
                .clickable(role = Role.Button) { expandedByUser = !expanded },
    )
    if (!expanded) return

    EditorTextField(
        form.connectTimeoutSeconds,
        { update { copy(connectTimeoutSeconds = it) } },
        R.string.provider_timeout_connect,
        errors.of(field = FormField.CONNECT_TIMEOUT, parseMessage = wholeNumber),
        KeyboardType.Number,
    )
    EditorTextField(
        form.readTimeoutSeconds,
        { update { copy(readTimeoutSeconds = it) } },
        R.string.provider_timeout_read,
        errors.of(field = FormField.READ_TIMEOUT, parseMessage = wholeNumber),
        KeyboardType.Number,
    )
    EditorTextField(
        form.requestTimeoutSeconds,
        { update { copy(requestTimeoutSeconds = it) } },
        R.string.provider_timeout_request,
        errors.of(ProblemTarget.TIMEOUTS, FormField.REQUEST_TIMEOUT, wholeNumber),
        KeyboardType.Number,
    )
    if (!openAi) return

    if (state.cleartextAvailable) {
        SwitchRow(R.string.provider_allow_cleartext, R.string.provider_allow_cleartext_description, form.allowCleartextHttp) {
            update { copy(allowCleartextHttp = it) }
        }
    }
    HeaderRowsEditor(
        rows = form.headers,
        revealed = state.revealedHeaders,
        errors = errors.of(ProblemTarget.CUSTOM_HEADERS, FormField.CUSTOM_HEADERS, R.string.provider_problem_headers_format),
        actions =
            HeaderRowsActions(
                onChange = { rows -> update { copy(headers = rows) } },
                onToggleReveal = actions.onToggleRevealHeader,
            ),
    )
    EditorTextField(
        form.extraBody,
        { update { copy(extraBody = it) } },
        R.string.provider_extra_body,
        errors.of(ProblemTarget.EXTRA_BODY, FormField.EXTRA_BODY, R.string.provider_problem_extra_body_format),
        multiline = true,
    )
}

@Composable
private fun ProviderTypeRow(type: LlmProviderName) {
    ListItem(
        overlineContent = { Text(stringResource(R.string.provider_field_type), style = MaterialTheme.typography.labelMedium) },
        headlineContent = { Text(stringResource(type.labelRes()), style = MaterialTheme.typography.bodyLarge) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** The messages to show under a field: validator problems filed under [ProblemTarget]s and the form's own parse errors. */
private class EditorErrors(
    private val state: ProviderEditorUiState,
) {
    private val problemsByTarget = state.problems.groupBy { it.target(state.form) }

    @Composable
    fun of(
        target: ProblemTarget? = null,
        field: FormField? = null,
        @StringRes parseMessage: Int = 0,
    ): List<String> =
        target?.let { problemsByTarget[it].orEmpty().map { problem -> problem.message() } }.orEmpty() +
            if (field != null && field in state.formErrors) listOf(stringResource(parseMessage)) else emptyList()
}

@Composable
private fun CredentialSection(
    state: ProviderEditorUiState,
    requiredKey: Boolean,
    errors: List<String>,
    actions: ProviderEditorActions,
) {
    val credential = state.credential
    val hasStored = credential.state == CredentialState.STORED
    // The key field carries its own error; the other states have none, so the problem is shown beneath them.
    val showsInput =
        credential.state != CredentialState.PROVIDED_BY_BUILD &&
            !credential.clearOnSave &&
            !(hasStored && !credential.replacing)
    when {
        credential.state == CredentialState.PROVIDED_BY_BUILD -> StatusText(R.string.provider_credential_from_build)
        credential.clearOnSave -> {
            StatusText(R.string.provider_credential_will_clear)
            TextButton(onClick = actions.onKeepCredential) { Text(stringResource(R.string.provider_credential_keep)) }
        }
        hasStored && !credential.replacing -> {
            StatusText(R.string.provider_credential_stored)
            Row {
                TextButton(onClick = actions.onReplaceCredential) { Text(stringResource(R.string.provider_credential_replace)) }
                TextButton(onClick = actions.onClearCredential) { Text(stringResource(R.string.provider_credential_clear)) }
            }
        }
        else -> {
            if (!hasStored) {
                val invalidated = credential.state == CredentialState.INVALIDATED
                StatusText(if (invalidated) R.string.provider_credential_invalidated else R.string.provider_credential_none)
            }
            EditorTextField(
                value = credential.input,
                onValueChange = actions.onCredentialInput,
                label = if (requiredKey) R.string.provider_credential_input else R.string.provider_credential_input_optional,
                errors = errors,
                secret = true,
                reveal = state.revealApiKey,
                onToggleReveal = actions.onToggleRevealApiKey,
            )
            if (hasStored) {
                TextButton(onClick = actions.onKeepCredential) { Text(stringResource(R.string.provider_credential_keep)) }
            }
        }
    }
    if (!showsInput) {
        errors.forEach { error ->
            Text(text = error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun ProfileActions(
    state: ProviderEditorUiState,
    actions: ProviderEditorActions,
) {
    if (state.isNew) return
    var confirmDelete by remember { mutableStateOf(false) }
    HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 24.dp)) {
        OutlinedButton(onClick = actions.onDuplicate) { Text(stringResource(R.string.provider_editor_duplicate)) }
        if (!state.isBuiltIn) {
            OutlinedButton(onClick = { confirmDelete = true }) {
                Text(stringResource(R.string.provider_editor_delete), color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.provider_editor_delete_title)) },
            text = { Text(stringResource(R.string.provider_editor_delete_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    actions.onDelete()
                }) { Text(stringResource(R.string.provider_editor_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.provider_dialog_cancel)) } },
        )
    }
}

@Composable
internal fun SectionTitle(
    @StringRes title: Int,
) {
    Text(
        text = stringResource(title),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp).semantics { heading() },
    )
}

@Composable
internal fun StatusText(
    @StringRes text: Int,
) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 4.dp),
    )
}

@Composable
private fun SwitchRow(
    @StringRes title: Int,
    @StringRes description: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(stringResource(title), style = MaterialTheme.typography.bodyLarge) },
        supportingContent = {
            Text(
                text = stringResource(description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
    )
}

@Composable
internal fun EditorTextField(
    value: String,
    onValueChange: (String) -> Unit,
    @StringRes label: Int,
    errors: List<String> = emptyList(),
    keyboardType: KeyboardType = KeyboardType.Text,
    secret: Boolean = false,
    multiline: Boolean = false,
    reveal: Boolean = false,
    onToggleReveal: (() -> Unit)? = null,
) {
    val toolbar = LocalTextToolbar.current
    val fieldToolbar = remember(toolbar, secret) { if (secret) PasteOnlyTextToolbar(toolbar) else toolbar }
    CompositionLocalProvider(LocalTextToolbar provides fieldToolbar) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(stringResource(label)) },
            isError = errors.isNotEmpty(),
            supportingText = errors.takeIf { it.isNotEmpty() }?.let { { Text(it.joinToString("\n")) } },
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            singleLine = !multiline,
            minLines = if (multiline) 3 else 1,
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = if (secret) KeyboardType.Password else keyboardType,
                    autoCorrectEnabled = !secret,
                ),
            visualTransformation = if (secret && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
            trailingIcon =
                if (secret && onToggleReveal != null) {
                    {
                        IconButton(onClick = onToggleReveal) {
                            Icon(
                                imageVector = if (reveal) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription =
                                    stringResource(
                                        if (reveal) R.string.provider_secret_hide else R.string.provider_secret_show,
                                    ),
                            )
                        }
                    }
                } else {
                    null
                },
            shape = if (multiline) RoundedCornerShape(24.dp) else CircleShape,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> OptionDropdown(
    label: String,
    selected: T,
    options: List<T>,
    labelOf: @Composable (T) -> String,
    onSelected: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = Modifier.padding(bottom = 8.dp)) {
        OutlinedTextField(
            value = labelOf(selected),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = true),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(labelOf(option)) },
                    onClick = {
                        onSelected(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

private enum class ProblemTarget {
    NAME,
    BASE_URL,
    CREDENTIAL,
    TEMPERATURE,
    TOP_P,
    MAX_TOKENS,
    CONTEXT_WINDOW,
    CONTEXT_BUDGET,
    MAX_TOOLS,
    MAX_TOOL_METADATA_CHARS,
    TIMEOUTS,
    AUTH_HEADER,
    CUSTOM_HEADERS,
    EXTRA_BODY,
}

/** The field a problem is shown under; a header name belongs to the key header field when it is the one being typed there. */
private fun ProfileProblem.target(form: ProviderForm): ProblemTarget =
    when (this) {
        ProfileProblem.BlankName, ProfileProblem.DuplicateName -> ProblemTarget.NAME
        is ProfileProblem.BaseUrl -> ProblemTarget.BASE_URL
        ProfileProblem.MissingCredential -> ProblemTarget.CREDENTIAL
        ProfileProblem.TemperatureOutOfRange -> ProblemTarget.TEMPERATURE
        ProfileProblem.TopPOutOfRange -> ProblemTarget.TOP_P
        ProfileProblem.NonPositiveMaxOutputTokens -> ProblemTarget.MAX_TOKENS
        ProfileProblem.NonPositiveContextWindow -> ProblemTarget.CONTEXT_WINDOW
        ProfileProblem.NonPositiveContextBudget -> ProblemTarget.CONTEXT_BUDGET
        ProfileProblem.ToolCountLimitOutOfRange -> ProblemTarget.MAX_TOOLS
        ProfileProblem.ToolMetadataLimitOutOfRange -> ProblemTarget.MAX_TOOL_METADATA_CHARS
        ProfileProblem.NonPositiveTimeout, ProfileProblem.RequestTimeoutBelowReadTimeout -> ProblemTarget.TIMEOUTS
        is ProfileProblem.InvalidHeaderName -> headerTarget(name, form)
        is ProfileProblem.ReservedHeaderName -> headerTarget(name, form)
        is ProfileProblem.InvalidHeaderValue -> headerTarget(name, form)
        is ProfileProblem.HeaderDefinedTwice -> ProblemTarget.CUSTOM_HEADERS
        is ProfileProblem.MissingSecretHeader -> ProblemTarget.CUSTOM_HEADERS
        is ProfileProblem.ReservedBodyKey -> ProblemTarget.EXTRA_BODY
        is ProfileProblem.SensitiveBodyKey -> ProblemTarget.EXTRA_BODY
    }

private fun headerTarget(
    name: String,
    form: ProviderForm,
): ProblemTarget =
    if ((form.authStyle == AuthStyle.NAMED_HEADER || form.authStyle == AuthStyle.CUSTOM_HEADER) && name == form.authHeaderName.trim()) {
        ProblemTarget.AUTH_HEADER
    } else {
        ProblemTarget.CUSTOM_HEADERS
    }

@Composable
private fun ProfileProblem.message(): String =
    when (this) {
        ProfileProblem.BlankName -> stringResource(R.string.provider_problem_blank_name)
        ProfileProblem.DuplicateName -> stringResource(R.string.provider_problem_duplicate_name)
        is ProfileProblem.BaseUrl -> stringResource(problem.messageRes())
        ProfileProblem.MissingCredential -> stringResource(R.string.provider_problem_missing_credential)
        ProfileProblem.TemperatureOutOfRange -> stringResource(R.string.provider_problem_temperature)
        ProfileProblem.TopPOutOfRange -> stringResource(R.string.provider_problem_top_p)
        ProfileProblem.NonPositiveMaxOutputTokens -> stringResource(R.string.provider_problem_max_output_tokens)
        ProfileProblem.NonPositiveContextWindow -> stringResource(R.string.provider_problem_context_window)
        ProfileProblem.NonPositiveContextBudget -> stringResource(R.string.provider_problem_context_window)
        ProfileProblem.ToolCountLimitOutOfRange ->
            stringResource(R.string.provider_problem_max_tools, ToolCallingSettings.MAX_TOOLS_LIMIT)
        ProfileProblem.ToolMetadataLimitOutOfRange ->
            stringResource(
                R.string.provider_problem_max_tool_metadata_chars,
                ToolCallingSettings.MIN_TOOL_METADATA_CHARS,
                ToolCallingSettings.MAX_TOOL_METADATA_CHARS_LIMIT,
            )
        ProfileProblem.NonPositiveTimeout -> stringResource(R.string.provider_problem_timeout_positive)
        ProfileProblem.RequestTimeoutBelowReadTimeout -> stringResource(R.string.provider_problem_timeout_order)
        is ProfileProblem.InvalidHeaderName -> stringResource(R.string.provider_problem_header_name, name)
        is ProfileProblem.ReservedHeaderName -> stringResource(R.string.provider_problem_header_reserved, name)
        is ProfileProblem.InvalidHeaderValue -> stringResource(R.string.provider_problem_header_value, name)
        is ProfileProblem.HeaderDefinedTwice -> stringResource(R.string.provider_problem_header_duplicate, name)
        is ProfileProblem.MissingSecretHeader -> stringResource(R.string.provider_problem_secret_header_missing, name)
        is ProfileProblem.ReservedBodyKey -> stringResource(R.string.provider_problem_body_reserved, key)
        is ProfileProblem.SensitiveBodyKey -> stringResource(R.string.provider_problem_body_sensitive, key)
    }

@StringRes
private fun BaseUrlValidator.Problem.messageRes(): Int =
    when (this) {
        BaseUrlValidator.Problem.BLANK -> R.string.provider_problem_url_blank
        BaseUrlValidator.Problem.MALFORMED -> R.string.provider_problem_url_malformed
        BaseUrlValidator.Problem.UNSUPPORTED_SCHEME -> R.string.provider_problem_url_scheme
        BaseUrlValidator.Problem.MISSING_HOST -> R.string.provider_problem_url_host
        BaseUrlValidator.Problem.HAS_USER_INFO -> R.string.provider_problem_url_user_info
        BaseUrlValidator.Problem.CLEARTEXT_NOT_ALLOWED -> R.string.provider_problem_url_cleartext
        BaseUrlValidator.Problem.CLEARTEXT_REQUIRES_DEV_MODE -> R.string.provider_problem_url_cleartext_dev
    }

@StringRes
private fun AuthStyle.labelRes(): Int =
    when (this) {
        AuthStyle.BEARER -> R.string.provider_auth_bearer
        AuthStyle.NAMED_HEADER -> R.string.provider_auth_named_header
        AuthStyle.CUSTOM_HEADER -> R.string.provider_auth_custom_header
        AuthStyle.NONE -> R.string.provider_auth_none
    }

@StringRes
private fun ReasoningEffortSetting.labelRes(): Int =
    when (this) {
        ReasoningEffortSetting.DEFAULT -> R.string.provider_reasoning_default
        ReasoningEffortSetting.LOW -> R.string.provider_reasoning_low
        ReasoningEffortSetting.MEDIUM -> R.string.provider_reasoning_medium
        ReasoningEffortSetting.HIGH -> R.string.provider_reasoning_high
    }

@StringRes
private fun TokenLimitParameter.labelRes(): Int =
    when (this) {
        TokenLimitParameter.AUTO -> R.string.provider_token_limit_auto
        TokenLimitParameter.MAX_TOKENS -> R.string.provider_token_limit_max_tokens
        TokenLimitParameter.MAX_COMPLETION_TOKENS -> R.string.provider_token_limit_max_completion_tokens
    }

@StringRes
private fun ParallelToolCallsSetting.labelRes(): Int =
    when (this) {
        ParallelToolCallsSetting.SERVER_DEFAULT -> R.string.provider_parallel_default
        ParallelToolCallsSetting.ON -> R.string.provider_parallel_on
        ParallelToolCallsSetting.OFF -> R.string.provider_parallel_off
    }

/** A revealed credential can be pasted into the field but not copied or cut out of it. */
private class PasteOnlyTextToolbar(private val delegate: TextToolbar) : TextToolbar by delegate {
    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
    ) = delegate.showMenu(rect, null, onPasteRequested, null, onSelectAllRequested)
}
