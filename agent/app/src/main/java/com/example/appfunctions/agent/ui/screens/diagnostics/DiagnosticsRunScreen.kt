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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.domain.diagnostics.CapturedPayload
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticRun
import com.example.appfunctions.agent.domain.diagnostics.LlmRequestRow
import com.example.appfunctions.agent.domain.diagnostics.ToolCallRow
import com.example.appfunctions.agent.domain.diagnostics.TraceEvent
import com.example.appfunctions.agent.ui.common.sensitiveClipEntry
import com.example.appfunctions.agent.ui.common.writeTextTo
import com.example.appfunctions.agent.ui.theme.AppFunctionsAgentTheme
import kotlinx.coroutines.launch

/** Stateful composable for the details of one recorded run. */
@Composable
fun DiagnosticsRunScreen(
    onBack: () -> Unit,
    viewModel: DiagnosticsRunViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val copied = stringResource(R.string.diagnostics_copied)
    val exported = stringResource(R.string.diagnostics_exported)
    val exportFailed = stringResource(R.string.diagnostics_export_failed)
    val title = stringResource(R.string.diagnostics_run_title)
    val exportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) {
                scope.launch {
                    val saved = writeTextTo(context, uri, viewModel.exportText())
                    snackbarHostState.showSnackbar(if (saved) exported else exportFailed)
                }
            }
        }
    DiagnosticsRunScreenContent(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        formatTimestamp = rememberTimestampFormatter(),
        onBack = onBack,
        onCopy = {
            scope.launch {
                clipboard.setClipEntry(sensitiveClipEntry(title, viewModel.exportText()))
                snackbarHostState.showSnackbar(copied)
            }
        },
        onExport = { exportLauncher.launch("agent-run-${uiState.run?.summary?.correlationId.orEmpty().take(ID_PREFIX_CHARS)}.json") },
        onCopyId = { id ->
            scope.launch {
                clipboard.setClipEntry(sensitiveClipEntry(title, id))
                snackbarHostState.showSnackbar(copied)
            }
        },
    )
}

/** Stateless composable for the details of one recorded run. */
@Composable
fun DiagnosticsRunScreenContent(
    uiState: DiagnosticsRunUiState,
    snackbarHostState: SnackbarHostState,
    formatTimestamp: (Long) -> String,
    onBack: () -> Unit,
    onCopy: () -> Unit = {},
    onExport: () -> Unit = {},
    onCopyId: (String) -> Unit = {},
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Unspecified,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = { DiagnosticsTopBar(R.string.diagnostics_run_title, onBack) },
    ) { paddingValues ->
        val run = uiState.run
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(paddingValues).padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (uiState.payloadInspectionActive) item(key = "banner") { PayloadBanner() }
            if (run == null) {
                if (uiState.loaded) item(key = "missing") { Text(stringResource(R.string.diagnostics_run_missing)) }
                return@LazyColumn
            }
            item(key = "actions") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onCopy) { Text(stringResource(R.string.diagnostics_copy)) }
                    OutlinedButton(onClick = onExport) { Text(stringResource(R.string.diagnostics_export)) }
                }
            }
            item(key = "summary") { SummaryCard(run, formatTimestamp, onCopyId) }
            if (run.summary.eventsTruncated) {
                item(key = "truncated") {
                    Text(
                        stringResource(R.string.diagnostics_events_truncated),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (uiState.breakdown.llmRequests.isNotEmpty()) {
                item(key = "requests-title") { SectionTitle(R.string.diagnostics_section_requests) }
                items(uiState.breakdown.llmRequests, key = { "request-${it.iteration}" }) { RequestRow(it) }
            }
            if (uiState.breakdown.toolCalls.isNotEmpty()) {
                item(key = "calls-title") { SectionTitle(R.string.diagnostics_section_calls) }
                items(uiState.breakdown.toolCalls.withIndex().toList(), key = { "call-${it.index}" }) { ToolCallCard(it.value) }
            }
            item(key = "timeline-title") { SectionTitle(R.string.diagnostics_section_timeline) }
            items(run.events.withIndex().toList(), key = { "event-${it.index}" }) { TimelineRow(it.value) }
            if (uiState.payloads.isNotEmpty()) {
                items(uiState.payloads, key = { "payload-${it.iteration}" }) { PayloadCard(it) }
            }
            item(key = "end") { Spacer(modifier = Modifier.padding(bottom = 16.dp)) }
        }
    }
}

@Composable
private fun SectionTitle(titleRes: Int) {
    Text(
        text = stringResource(titleRes),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun SummaryCard(
    run: DiagnosticRun,
    formatTimestamp: (Long) -> String,
    onCopyId: (String) -> Unit,
) {
    val summary = run.summary
    val unreported = stringResource(R.string.diagnostics_label_unreported)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LabeledValue(R.string.diagnostics_label_status, stringResource(summary.status.labelRes()), valueColor = summary.status.color())
            summary.errorCategory?.let { LabeledValue(R.string.diagnostics_label_error, stringResource(it.labelRes())) }
            LabeledValue(R.string.diagnostics_label_provider, summary.provider?.providerType ?: unreported)
            LabeledValue(R.string.diagnostics_label_model, summary.provider?.modelId ?: unreported)
            LabeledValue(R.string.diagnostics_label_endpoint, summary.provider?.endpoint?.ifEmpty { null } ?: unreported)
            summary.provider?.capabilities?.takeIf { it.isNotEmpty() }?.let { names ->
                val labels = names.map { name -> capabilityLabelRes(name)?.let { stringResource(it) } ?: name }
                LabeledValue(R.string.diagnostics_label_capabilities, labels.joinToString(", "))
            }
            LabeledValue(R.string.diagnostics_label_started, formatTimestamp(summary.startedAtEpochMillis))
            LabeledValue(R.string.diagnostics_label_duration, formatDuration(summary.totalDurationMillis))
            LabeledValue(R.string.diagnostics_label_active_duration, formatDuration(summary.activeDurationMillis))
            LabeledValue(R.string.diagnostics_label_iterations, summary.iterations.toString())
            LabeledValue(R.string.diagnostics_label_tool_calls, summary.toolCallCount.toString())
            LabeledValue(
                R.string.diagnostics_label_tokens,
                if (summary.totalTokens > 0) summary.totalTokens.toString() else unreported,
            )
            LabeledValue(R.string.diagnostics_label_correlation, summary.correlationId, monospace = true)
            TextButton(onClick = { onCopyId(summary.correlationId) }) { Text(stringResource(R.string.diagnostics_copy_id)) }
        }
    }
}

@Composable
private fun LabeledValue(
    labelRes: Int,
    value: String,
    monospace: Boolean = false,
    valueColor: Color = Color.Unspecified,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 96.dp, max = 132.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (monospace) FontFamily.Monospace else null,
            color = valueColor,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun RequestRow(row: LlmRequestRow) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.diagnostics_request_title, row.iteration), style = MaterialTheme.typography.titleSmall)
            val facts =
                listOfNotNull(
                    row.durationMillis?.let { formatDuration(it) },
                    row.httpStatus?.let { stringResource(R.string.diagnostics_http, it) },
                    row.attempts?.takeIf { it > 1 }?.let { stringResource(R.string.diagnostics_attempts, it) },
                    row.totalTokens?.let { stringResource(R.string.diagnostics_request_tokens, it) },
                    row.finishReason?.lowercase()?.replace('_', ' '),
                    row.errorCategory?.let { stringResource(it.labelRes()) },
                )
            if (facts.isNotEmpty()) {
                Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ToolCallCard(row: ToolCallRow) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.functionId ?: row.callId, style = MaterialTheme.typography.titleSmall)
            row.rejectedReason?.let {
                Text(
                    stringResource(R.string.diagnostics_call_refused, it),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            val decision = confirmationLabelRes(row.confirmation)
            if (decision != null) {
                Text(
                    text =
                        stringResource(
                            R.string.diagnostics_call_confirmation,
                            stringResource(decision),
                            formatDuration(row.confirmationWaitMillis ?: 0),
                        ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (row.outcome != null) {
                Text(
                    text =
                        stringResource(
                            R.string.diagnostics_call_execution,
                            listOfNotNull(row.outcome.lowercase().replace('_', ' '), row.reason).joinToString(" · "),
                            formatDuration(row.executionMillis ?: 0),
                        ),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else if (row.rejectedReason == null) {
                Text(stringResource(R.string.diagnostics_call_not_run), style = MaterialTheme.typography.bodySmall)
            }
            row.errorCategory?.let {
                Text(stringResource(it.labelRes()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun TimelineRow(event: TraceEvent) {
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "+${event.elapsedMillis} ms",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(min = 72.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(event.type.labelRes()), style = MaterialTheme.typography.bodyMedium)
                eventDetail(event)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        HorizontalDivider(modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun PayloadCard(payload: CapturedPayload) {
    var shown by rememberSaveable(payload.iteration) { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.diagnostics_request_title, payload.iteration), style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = { shown = !shown }) {
                Text(stringResource(if (shown) R.string.diagnostics_payload_hide else R.string.diagnostics_payload_show))
            }
            if (shown) {
                Text(stringResource(R.string.diagnostics_payload_request), style = MaterialTheme.typography.labelMedium)
                Text(payload.request, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                Text(stringResource(R.string.diagnostics_payload_response), style = MaterialTheme.typography.labelMedium)
                Text(payload.response, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

private const val ID_PREFIX_CHARS = 8

@Preview(showBackground = true)
@Composable
private fun DiagnosticsRunScreenPreview() {
    AppFunctionsAgentTheme {
        DiagnosticsRunScreenContent(
            uiState = DiagnosticsRunUiState(loaded = true),
            snackbarHostState = remember { SnackbarHostState() },
            formatTimestamp = { "Jan 1, 2026 10:00" },
            onBack = {},
        )
    }
}
