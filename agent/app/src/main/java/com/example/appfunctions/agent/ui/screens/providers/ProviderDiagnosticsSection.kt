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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.domain.providers.DiagnosticScope
import com.example.appfunctions.agent.domain.providers.DiagnosticStatus
import com.example.appfunctions.agent.domain.providers.DiagnosticsReport
import com.example.appfunctions.agent.domain.providers.ObservedFacts
import com.example.appfunctions.agent.domain.providers.StepResult
import com.example.appfunctions.agent.llm.core.ProviderCapabilities
import com.example.appfunctions.agent.llm.core.isSupported
import java.text.NumberFormat

/** The two explicit tests and their results; nothing here runs on its own, since a full test can cost quota. */
@Composable
internal fun DiagnosticsSection(
    test: ConnectionTestUiState,
    onRun: (DiagnosticScope) -> Unit,
) {
    val running = test is ConnectionTestUiState.Running
    SectionTitle(R.string.provider_section_test)
    StatusText(R.string.provider_diag_quota_note)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        OutlinedButton(onClick = { onRun(DiagnosticScope.CHECK) }, enabled = !running) {
            Text(stringResource(R.string.provider_diag_check))
        }
        Button(onClick = { onRun(DiagnosticScope.FULL) }, enabled = !running) {
            Text(stringResource(R.string.provider_diag_full))
        }
    }
    Column(modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        when (test) {
            ConnectionTestUiState.Idle -> Unit
            is ConnectionTestUiState.Running -> RunningRow(test.scope)
            ConnectionTestUiState.Invalid ->
                Text(
                    text = stringResource(R.string.provider_diag_invalid),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            is ConnectionTestUiState.Done -> ReportView(test.report)
        }
    }
}

@Composable
private fun RunningRow(scope: DiagnosticScope) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        Text(
            text =
                stringResource(
                    if (scope == DiagnosticScope.FULL) R.string.provider_diag_running_full else R.string.provider_diag_running_check,
                ),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
internal fun ReportView(report: DiagnosticsReport) {
    report.steps.forEach { StepRow(it) }
    report.expectedCapabilities?.let { CapabilitiesPanel(it) }
    ObservedPanel(report.observed)
}

@Composable
private fun StepRow(result: StepResult) {
    val statusLabel = stringResource(result.status.labelRes())
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(mergeDescendants = true) {},
    ) {
        Icon(
            imageVector = result.status.icon(),
            contentDescription = statusLabel,
            tint = result.status.tint(),
            modifier = Modifier.size(24.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(result.step.titleRes()), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                result.latencyMillis?.let {
                    Text(
                        text = stringResource(R.string.provider_diag_latency, it),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(statusLabel, style = MaterialTheme.typography.labelMedium, color = result.status.tint())
            result.finding?.let {
                Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CapabilitiesPanel(capabilities: ProviderCapabilities) {
    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Text(stringResource(R.string.provider_diag_capabilities_title), style = MaterialTheme.typography.titleSmall)
    StatusText(R.string.provider_diag_capabilities_note)
    CapabilityRow(R.string.provider_diag_cap_tools, capabilities.toolCalling.isSupported)
    CapabilityRow(R.string.provider_diag_cap_parallel, capabilities.parallelToolCalls.isSupported)
    CapabilityRow(R.string.provider_diag_cap_streaming, capabilities.streaming.isSupported)
    CapabilityRow(R.string.provider_diag_cap_reasoning, capabilities.reasoningEffort.isSupported)
    CapabilityRow(R.string.provider_diag_cap_limit, capabilities.outputLimit.isSupported)
    CapabilityRow(R.string.provider_diag_cap_strict, capabilities.strictToolSchemas.isSupported)
    capabilities.contextWindowTokens?.let {
        val formatted = stringResource(R.string.provider_diag_cap_context_value, NumberFormat.getIntegerInstance().format(it))
        LabeledValue(stringResource(R.string.provider_diag_cap_context), formatted)
    }
}

@Composable
private fun CapabilityRow(
    labelRes: Int,
    expected: Boolean,
) {
    LabeledValue(stringResource(labelRes), stringResource(if (expected) R.string.provider_diag_cap_yes else R.string.provider_diag_cap_no))
}

@Composable
private fun LabeledValue(
    label: String,
    value: String,
) {
    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ObservedPanel(observed: ObservedFacts) {
    val lines = mutableListOf<String>()
    observed.listedModelCount?.let { lines += stringResource(R.string.provider_diag_observed_models, it) }
    observed.usage?.let { usage ->
        val format = NumberFormat.getIntegerInstance()
        val unknown = stringResource(R.string.provider_diag_observed_unknown)

        fun show(count: Int?) = count?.let(format::format) ?: unknown
        lines +=
            stringResource(
                R.string.provider_diag_observed_usage,
                show(usage.promptTokens),
                show(usage.completionTokens),
                show(usage.totalTokens),
            )
    }
    observed.toolCallSeen?.let {
        lines += stringResource(if (it) R.string.provider_diag_observed_tool_yes else R.string.provider_diag_observed_tool_no)
    }
    if (lines.isEmpty()) return
    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Text(stringResource(R.string.provider_diag_observed_title), style = MaterialTheme.typography.titleSmall)
    lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
}

private fun DiagnosticStatus.icon(): ImageVector =
    when (this) {
        DiagnosticStatus.PASSED -> Icons.Default.CheckCircle
        DiagnosticStatus.WARNING -> Icons.Default.Warning
        DiagnosticStatus.FAILED -> Icons.Default.Error
        DiagnosticStatus.SKIPPED, DiagnosticStatus.NOT_RUN -> Icons.Default.RemoveCircleOutline
    }

@Composable
private fun DiagnosticStatus.tint(): Color =
    when (this) {
        DiagnosticStatus.PASSED -> MaterialTheme.colorScheme.primary
        DiagnosticStatus.WARNING -> MaterialTheme.colorScheme.tertiary
        DiagnosticStatus.FAILED -> MaterialTheme.colorScheme.error
        DiagnosticStatus.SKIPPED, DiagnosticStatus.NOT_RUN -> MaterialTheme.colorScheme.onSurfaceVariant
    }
