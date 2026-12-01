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
package com.example.appfunctions.agent.ui.screens.diagnostics

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsSettings
import com.example.appfunctions.agent.domain.diagnostics.PayloadInspectionState
import com.example.appfunctions.agent.domain.diagnostics.RunStatus
import com.example.appfunctions.agent.domain.diagnostics.RunSummary
import com.example.appfunctions.agent.ui.common.sensitiveClipEntry
import com.example.appfunctions.agent.ui.common.writeTextTo
import com.example.appfunctions.agent.ui.theme.AppFunctionsAgentTheme
import kotlinx.coroutines.launch

private const val EXPORT_FILE_NAME = "agent-diagnostics.json"

/** Stateful composable for the diagnostics screen: the recorded runs and what is recorded. */
@Composable
fun DiagnosticsScreen(
    onBack: () -> Unit,
    onOpenRun: (String) -> Unit,
    viewModel: DiagnosticsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val copied = stringResource(R.string.diagnostics_copied)
    val exported = stringResource(R.string.diagnostics_exported)
    val exportFailed = stringResource(R.string.diagnostics_export_failed)
    val title = stringResource(R.string.diagnostics_title)
    val exportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) {
                scope.launch {
                    val saved = writeTextTo(context, uri, viewModel.exportText())
                    snackbarHostState.showSnackbar(if (saved) exported else exportFailed)
                }
            }
        }
    DiagnosticsScreenContent(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        formatTimestamp = rememberTimestampFormatter(),
        onBack = onBack,
        onOpenRun = onOpenRun,
        onEnabledChange = viewModel::onEnabledChange,
        onRetentionDaysChange = viewModel::onRetentionDaysChange,
        onMaxRunsChange = viewModel::onMaxRunsChange,
        onCopyAll = {
            scope.launch {
                clipboard.setClipEntry(sensitiveClipEntry(title, viewModel.exportText()))
                snackbarHostState.showSnackbar(copied)
            }
        },
        onExportAll = { exportLauncher.launch(EXPORT_FILE_NAME) },
        onClear = viewModel::onClear,
        onActivatePayloadInspection = viewModel::onActivatePayloadInspection,
        onDeactivatePayloadInspection = viewModel::onDeactivatePayloadInspection,
    )
}

/** Stateless composable for the diagnostics screen. */
@Composable
fun DiagnosticsScreenContent(
    uiState: DiagnosticsUiState,
    snackbarHostState: SnackbarHostState,
    formatTimestamp: (Long) -> String,
    onBack: () -> Unit,
    onOpenRun: (String) -> Unit = {},
    onEnabledChange: (Boolean) -> Unit = {},
    onRetentionDaysChange: (Int) -> Unit = {},
    onMaxRunsChange: (Int) -> Unit = {},
    onCopyAll: () -> Unit = {},
    onExportAll: () -> Unit = {},
    onClear: () -> Unit = {},
    onActivatePayloadInspection: () -> Unit = {},
    onDeactivatePayloadInspection: () -> Unit = {},
) {
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var confirmPayload by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Unspecified,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = { DiagnosticsTopBar(R.string.diagnostics_title, onBack) },
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(paddingValues).padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "intro") {
                Text(
                    text = stringResource(R.string.diagnostics_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (uiState.payloadInspection is PayloadInspectionState.Active) {
                item(key = "banner") { PayloadBanner() }
            }
            item(key = "settings") { SettingsCard(uiState.settings, onEnabledChange, onRetentionDaysChange, onMaxRunsChange) }
            if (uiState.payloadInspection !is PayloadInspectionState.Unavailable) {
                item(key = "payload") {
                    PayloadInspectionCard(
                        active = uiState.payloadInspection is PayloadInspectionState.Active,
                        capturedCount = uiState.capturedPayloadCount,
                        onActivate = { confirmPayload = true },
                        onDeactivate = onDeactivatePayloadInspection,
                    )
                }
            }
            item(key = "actions") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onCopyAll,
                        enabled = uiState.runs.isNotEmpty(),
                    ) { Text(stringResource(R.string.diagnostics_copy_all)) }
                    OutlinedButton(
                        onClick = onExportAll,
                        enabled = uiState.runs.isNotEmpty(),
                    ) { Text(stringResource(R.string.diagnostics_export_all)) }
                    TextButton(onClick = { confirmClear = true }, enabled = uiState.runs.isNotEmpty()) {
                        Text(stringResource(R.string.diagnostics_clear_all))
                    }
                }
            }
            item(key = "runs-title") {
                Text(
                    text = stringResource(R.string.diagnostics_runs_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { heading() },
                )
            }
            if (uiState.runs.isEmpty()) {
                item(key = "runs-empty") {
                    Text(
                        text =
                            stringResource(
                                if (uiState.settings.enabled) R.string.diagnostics_no_runs else R.string.diagnostics_off_notice,
                            ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            items(uiState.runs, key = { it.correlationId }) { run -> RunRow(run, formatTimestamp, onOpenRun) }
            item(key = "end") { Spacer(modifier = Modifier.padding(bottom = 16.dp)) }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.diagnostics_clear_title)) },
            text = { Text(stringResource(R.string.diagnostics_clear_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClear()
                    },
                ) { Text(stringResource(R.string.diagnostics_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.diagnostics_cancel)) } },
        )
    }
    if (confirmPayload) {
        AlertDialog(
            onDismissRequest = { confirmPayload = false },
            title = { Text(stringResource(R.string.diagnostics_payload_confirm_title)) },
            text = { Text(stringResource(R.string.diagnostics_payload_confirm_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmPayload = false
                        onActivatePayloadInspection()
                    },
                ) { Text(stringResource(R.string.diagnostics_payload_activate)) }
            },
            dismissButton = { TextButton(onClick = { confirmPayload = false }) { Text(stringResource(R.string.diagnostics_cancel)) } },
        )
    }
}

@Composable
internal fun DiagnosticsTopBar(
    titleRes: Int,
    onBack: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(R.string.diagnostics_back),
            modifier = Modifier.clickable(role = Role.Button) { onBack() },
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(text = stringResource(titleRes), style = MaterialTheme.typography.headlineMedium)
    }
}

@Composable
internal fun PayloadBanner() {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.diagnostics_payload_banner),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun SettingsCard(
    settings: DiagnosticsSettings,
    onEnabledChange: (Boolean) -> Unit,
    onRetentionDaysChange: (Int) -> Unit,
    onMaxRunsChange: (Int) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    Modifier.fillMaxWidth().toggleable(
                        value = settings.enabled,
                        role = Role.Switch,
                        onValueChange = onEnabledChange,
                    ),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.diagnostics_recording), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.diagnostics_recording_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = settings.enabled, onCheckedChange = null)
            }
            if (settings.enabled) {
                NumberSetting(
                    label = R.string.diagnostics_retention_days,
                    unit = R.string.diagnostics_unit_days,
                    stored = settings.retentionDays,
                    range = DiagnosticsSettings.MIN_RETENTION_DAYS..DiagnosticsSettings.MAX_RETENTION_DAYS,
                    onChange = onRetentionDaysChange,
                )
                NumberSetting(
                    label = R.string.diagnostics_max_runs,
                    unit = R.string.diagnostics_unit_runs,
                    stored = settings.maxRuns,
                    range = DiagnosticsSettings.MIN_RUNS..DiagnosticsSettings.MAX_RUNS,
                    onChange = onMaxRunsChange,
                )
            }
        }
    }
}

@Composable
private fun NumberSetting(
    label: Int,
    unit: Int,
    stored: Int,
    range: IntRange,
    onChange: (Int) -> Unit,
) {
    var text by remember(stored) { mutableStateOf(stored.toString()) }
    val valid = text.toIntOrNull()?.let { it in range } == true
    // A change can delete recorded runs, so it is saved when the person is done typing, not on every digit.
    val commit = { text.toIntOrNull()?.takeIf { it in range && it != stored }?.let(onChange) }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text(stringResource(label)) },
        suffix = { Text(stringResource(unit)) },
        isError = !valid,
        supportingText = if (valid) null else ({ Text(stringResource(R.string.diagnostics_range, range.first, range.last)) }),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { commit() }),
        modifier = Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused) commit() },
    )
}

@Composable
private fun PayloadInspectionCard(
    active: Boolean,
    capturedCount: Int,
    onActivate: () -> Unit,
    onDeactivate: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.diagnostics_payload_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() },
            )
            Text(text = stringResource(R.string.diagnostics_payload_warning), style = MaterialTheme.typography.bodySmall)
            if (active) {
                Text(
                    text = stringResource(R.string.diagnostics_payload_captured, capturedCount),
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = onDeactivate) { Text(stringResource(R.string.diagnostics_payload_deactivate)) }
            } else {
                OutlinedButton(onClick = onActivate) { Text(stringResource(R.string.diagnostics_payload_activate)) }
            }
        }
    }
}

@Composable
private fun RunRow(
    run: RunSummary,
    formatTimestamp: (Long) -> String,
    onOpenRun: (String) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpenRun(run.correlationId) }) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(run.status.labelRes()),
                    style = MaterialTheme.typography.titleSmall,
                    color = run.status.color(),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(run.kind.labelRes()),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = formatTimestamp(run.startedAtEpochMillis),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text =
                    run.provider?.let { listOfNotNull(it.providerType, it.modelId).joinToString(" · ") }
                        ?: stringResource(R.string.diagnostics_unknown_provider),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text =
                    stringResource(
                        R.string.diagnostics_run_stats,
                        formatDuration(run.totalDurationMillis),
                        run.iterations,
                        run.toolCallCount,
                    ),
                style = MaterialTheme.typography.bodySmall,
            )
            val detail =
                listOfNotNull(
                    run.errorCategory?.let { stringResource(it.labelRes()) },
                    run.totalTokens.takeIf { it > 0 }?.let { stringResource(R.string.diagnostics_tokens, it) },
                ).joinToString(" · ")
            if (detail.isNotEmpty()) {
                Text(text = detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun RunStatus.color(): Color =
    when (this) {
        RunStatus.FAILED, RunStatus.PROVIDER_UNAVAILABLE -> MaterialTheme.colorScheme.error
        RunStatus.SUCCEEDED -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }

@Preview(showBackground = true)
@Composable
private fun DiagnosticsScreenPreview() {
    AppFunctionsAgentTheme {
        DiagnosticsScreenContent(
            uiState = DiagnosticsUiState(),
            snackbarHostState = remember { SnackbarHostState() },
            formatTimestamp = { "Jan 1, 2026 10:00" },
            onBack = {},
        )
    }
}
