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
package com.example.appfunctions.agent.ui.screens.tools

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.domain.tools.ClassificationSource
import com.example.appfunctions.agent.domain.tools.ConfirmationRules
import com.example.appfunctions.agent.domain.tools.ExclusionReason
import com.example.appfunctions.agent.domain.tools.ExecutionMode
import com.example.appfunctions.agent.domain.tools.FunctionFilter
import com.example.appfunctions.agent.domain.tools.InspectedApp
import com.example.appfunctions.agent.domain.tools.InspectedFunction
import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.domain.tools.StrictStatus
import com.example.appfunctions.agent.domain.tools.ToolAvailability
import com.example.appfunctions.agent.domain.tools.ToolExposureMode
import com.example.appfunctions.agent.domain.tools.ToolInspection
import com.example.appfunctions.agent.domain.tools.ToolPolicy
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.ui.components.labelRes
import java.text.DateFormat
import java.util.Date

/** Stateful composable for the tool exposure screen. */
@Composable
fun ToolExposureScreen(
    onBack: () -> Unit,
    onOpenFunction: (ToolRef) -> Unit = {},
    viewModel: ToolExposureViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ToolExposureScreenContent(
        uiState = uiState,
        onBack = onBack,
        onAllowlistOnlyChange = viewModel::onAllowlistOnlyChange,
        onPackageAllowedChange = viewModel::onPackageAllowedChange,
        onFunctionOfferedChange = viewModel::onFunctionOfferedChange,
        onPolicyChange = viewModel::onPolicyChange,
        onPolicyClear = viewModel::onPolicyClear,
        onProfileSelected = viewModel::onProfileSelected,
        onToggleExpanded = viewModel::onToggleExpanded,
        onRefresh = viewModel::onRefresh,
        onQueryChange = viewModel::onQueryChange,
        onFilterChange = viewModel::onFilterChange,
        onExecutionModeChange = viewModel::onExecutionModeChange,
        onOpenFunction = onOpenFunction,
    )
}

/** Stateless composable for the tool exposure screen; [formatTime] shows when the catalog was last read. */
@Composable
fun ToolExposureScreenContent(
    uiState: ToolExposureUiState,
    onBack: () -> Unit,
    onAllowlistOnlyChange: (Boolean) -> Unit,
    onPackageAllowedChange: (String, Boolean) -> Unit,
    onFunctionOfferedChange: (ToolRef, Boolean) -> Unit,
    onPolicyChange: (ToolRef, ToolPolicy) -> Unit,
    onPolicyClear: (ToolRef) -> Unit,
    onProfileSelected: (String) -> Unit,
    onToggleExpanded: (ToolRef) -> Unit,
    onRefresh: () -> Unit,
    formatTime: (Long) -> String = ::deviceTime,
    onQueryChange: (String) -> Unit = {},
    onFilterChange: (FunctionFilter) -> Unit = {},
    onExecutionModeChange: (InspectedFunction, ExecutionMode) -> Unit = { _, _ -> },
    onOpenFunction: (ToolRef) -> Unit = {},
) {
    val inspection = uiState.inspection
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Unspecified,
        topBar = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.tool_exposure_back),
                    modifier = Modifier.clickable(role = Role.Button) { onBack() },
                )
                Spacer(modifier = Modifier.width(16.dp))
                Text(text = stringResource(R.string.tool_exposure_title), style = MaterialTheme.typography.headlineMedium)
            }
        },
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(paddingValues).padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = "mode") {
                SwitchRow(
                    title = stringResource(R.string.tool_exposure_allowlist_only),
                    description = stringResource(R.string.tool_exposure_allowlist_only_description),
                    checked = inspection.settings.mode == ToolExposureMode.ALLOWLIST,
                    onCheckedChange = onAllowlistOnlyChange,
                )
            }
            item(key = "preview") { PreviewSection(inspection, onProfileSelected) }
            item(key = "refresh") { RefreshRow(inspection, uiState.isRefreshing, formatTime, onRefresh) }
            item(key = "search") { SearchAndFilter(uiState.query, uiState.filter, onQueryChange, onFilterChange) }
            if (inspection.isLoaded && inspection.apps.isEmpty()) {
                item(key = "empty") { Text(stringResource(R.string.tool_exposure_empty), style = MaterialTheme.typography.bodyMedium) }
            } else if (uiState.isFiltering && uiState.visibleApps.isEmpty()) {
                item(
                    key = "no-match",
                ) { Text(stringResource(R.string.tool_search_no_results), style = MaterialTheme.typography.bodyMedium) }
            }
            items(uiState.visibleApps, key = { it.packageName }) { app ->
                AppSection(
                    app = app,
                    allowlistMode = inspection.settings.mode == ToolExposureMode.ALLOWLIST,
                    expanded = uiState.expanded,
                    onPackageAllowedChange = onPackageAllowedChange,
                    onFunctionOfferedChange = onFunctionOfferedChange,
                    onPolicyChange = onPolicyChange,
                    onPolicyClear = onPolicyClear,
                    onToggleExpanded = onToggleExpanded,
                    onExecutionModeChange = onExecutionModeChange,
                    onOpenFunction = onOpenFunction,
                )
            }
        }
    }
}

private fun deviceTime(millis: Long): String = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(millis))

@Composable
private fun SwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun PreviewSection(
    inspection: ToolInspection,
    onProfileSelected: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (inspection.profiles.isNotEmpty()) {
            ProfileDropdown(inspection, onProfileSelected)
        }
        val budget = inspection.budget
        if (budget != null) {
            Text(
                stringResource(R.string.tool_exposure_usage_tools, inspection.usage.count, budget.maxTools),
                style = MaterialTheme.typography.bodyMedium,
            )
            LinearProgressIndicator(
                progress = { (inspection.usage.count.toFloat() / budget.maxTools).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                stringResource(R.string.tool_exposure_usage_chars, inspection.usage.chars, budget.maxMetadataChars),
                style = MaterialTheme.typography.bodyMedium,
            )
            LinearProgressIndicator(
                progress = { (inspection.usage.chars.toFloat() / budget.maxMetadataChars).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (!inspection.toolCallingEnabled) Note(R.string.tool_exposure_tool_calling_off)
        if (inspection.wouldFallBackToDiscovery) Note(R.string.tool_exposure_fallback)
        if (inspection.progressiveToolDisclosure && inspection.toolCallingEnabled) Note(R.string.tool_exposure_progressive_on)
        if (inspection.strictRequested) Note(R.string.tool_exposure_strict_on)
    }
}

@Composable
private fun Note(
    @StringRes text: Int,
) {
    Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileDropdown(
    inspection: ToolInspection,
    onProfileSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = inspection.profiles.firstOrNull { it.id == inspection.selectedProfileId }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = selected?.name.orEmpty(),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(stringResource(R.string.tool_exposure_preview_provider)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = true),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            inspection.profiles.forEach { profile ->
                DropdownMenuItem(
                    text = { Text(profile.name) },
                    onClick = {
                        onProfileSelected(profile.id)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun RefreshRow(
    inspection: ToolInspection,
    isRefreshing: Boolean,
    formatTime: (Long) -> String,
    onRefresh: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text =
                    if (inspection.refreshedAtMillis > 0) {
                        stringResource(R.string.tool_exposure_updated, formatTime(inspection.refreshedAtMillis))
                    } else {
                        stringResource(R.string.tool_exposure_not_read)
                    },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRefresh, enabled = !isRefreshing) { Text(stringResource(R.string.tool_exposure_refresh)) }
        }
        inspection.error?.let {
            Caption(stringResource(R.string.tool_exposure_read_error, it), MaterialTheme.colorScheme.error)
        }
        HorizontalDivider(modifier = Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun AppSection(
    app: InspectedApp,
    allowlistMode: Boolean,
    expanded: Set<ToolRef>,
    onPackageAllowedChange: (String, Boolean) -> Unit,
    onFunctionOfferedChange: (ToolRef, Boolean) -> Unit,
    onPolicyChange: (ToolRef, ToolPolicy) -> Unit,
    onPolicyClear: (ToolRef) -> Unit,
    onToggleExpanded: (ToolRef) -> Unit,
    onExecutionModeChange: (InspectedFunction, ExecutionMode) -> Unit,
    onOpenFunction: (ToolRef) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (app.isAgentTools) stringResource(R.string.tool_exposure_agent_tools) else app.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (!app.isAgentTools) {
                    Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val offered = app.functions.count { it.availability == ToolAvailability.Exposed }
                Text(
                    stringResource(R.string.tool_exposure_app_summary, offered, app.functions.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!app.isConnected) {
                    Caption(stringResource(R.string.tool_exposure_app_disconnected), MaterialTheme.colorScheme.error)
                }
            }
            if (allowlistMode && !app.isAgentTools) {
                Text(stringResource(R.string.tool_exposure_allow_app), style = MaterialTheme.typography.bodyMedium)
                Checkbox(checked = app.isAllowed, onCheckedChange = { onPackageAllowedChange(app.packageName, it) })
            }
        }
        app.functions.forEach { function ->
            FunctionRow(
                function = function,
                canToggle = !app.isAgentTools && function.availability.canBeOffered(),
                isExpanded = function.ref in expanded,
                onOfferedChange = { onFunctionOfferedChange(function.ref, it) },
                onPolicyChange = { onPolicyChange(function.ref, it) },
                onPolicyClear = { onPolicyClear(function.ref) },
                canSetPolicy = !app.isAgentTools,
                onToggleExpanded = { onToggleExpanded(function.ref) },
                onExecutionModeChange = { onExecutionModeChange(function, it) },
                onOpenFunction = { onOpenFunction(function.ref) },
            )
        }
    }
}

@Composable
private fun FunctionRow(
    function: InspectedFunction,
    canToggle: Boolean,
    isExpanded: Boolean,
    onOfferedChange: (Boolean) -> Unit,
    onPolicyChange: (ToolPolicy) -> Unit,
    onPolicyClear: () -> Unit,
    canSetPolicy: Boolean,
    onToggleExpanded: () -> Unit,
    onExecutionModeChange: (ExecutionMode) -> Unit,
    onOpenFunction: () -> Unit,
) {
    val detailsLabel = stringResource(if (isExpanded) R.string.tool_exposure_hide_details else R.string.tool_exposure_show_details)
    val offerLabel = "${stringResource(R.string.tool_exposure_offer)} ${function.ref.functionId.substringAfterLast('#')}"
    Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier.weight(1f).clickable(onClickLabel = detailsLabel, role = Role.Button, onClick = onToggleExpanded),
            ) {
                Text(function.ref.functionId.substringAfterLast('#'), style = MaterialTheme.typography.bodyLarge)
                Text(function.availability.label(), style = MaterialTheme.typography.bodySmall, color = function.availability.color())
            }
            Icon(
                imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
            )
            if (canToggle) {
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = !function.isHidden,
                    onCheckedChange = onOfferedChange,
                    modifier = Modifier.semantics { contentDescription = offerLabel },
                )
            }
        }
        if (isExpanded) {
            if (canSetPolicy) PolicyControls(function, onPolicyChange, onPolicyClear, onExecutionModeChange)
            FunctionDetails(function)
            TextButton(onClick = onOpenFunction, modifier = Modifier.padding(start = 8.dp)) {
                Text(stringResource(R.string.tool_exposure_inspect))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PolicyControls(
    function: InspectedFunction,
    onPolicyChange: (ToolPolicy) -> Unit,
    onPolicyClear: () -> Unit,
    onExecutionModeChange: (ExecutionMode) -> Unit,
) {
    val policy = function.policy
    val readOnly = policy.risk == RiskCategory.READ_ONLY
    Column(modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 4.dp)) {
        SubHeading(R.string.tool_policy_heading)
        ExecutionModeControl(function, onExecutionModeChange)
        Text(stringResource(R.string.tool_policy_risk), style = MaterialTheme.typography.bodyMedium)
        Caption(stringResource(R.string.tool_policy_risk_hint))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RiskCategory.entries.forEach { risk ->
                FilterChip(
                    selected = policy.risk == risk,
                    onClick = { onPolicyChange(policy.copy(risk = risk)) },
                    label = { Text(stringResource(risk.labelRes())) },
                )
            }
            if (function.classification == ClassificationSource.USER) {
                TextButton(onClick = onPolicyClear) { Text(stringResource(R.string.tool_policy_use_default)) }
            }
        }
        Caption(stringResource(function.classification.labelRes()))
        Caption(
            stringResource(
                when {
                    policy.risk in ConfirmationRules.ALWAYS_CONFIRMED -> R.string.tool_policy_asks_always
                    policy.requiresConfirmation -> R.string.tool_policy_asks_function
                    function.needsConfirmation -> R.string.tool_policy_asks_rule
                    else -> R.string.tool_policy_asks_never
                },
            ),
        )
        PolicySwitch(R.string.tool_policy_parallel, R.string.tool_policy_parallel_hint, policy.parallelSafe, readOnly) {
            onPolicyChange(policy.copy(parallelSafe = it))
        }
        if (function.keyParameters.isNotEmpty()) {
            Text(stringResource(R.string.tool_policy_idempotency), style = MaterialTheme.typography.bodyMedium)
            Caption(stringResource(R.string.tool_policy_idempotency_hint))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = policy.idempotencyKeyParameter == null,
                    onClick = { onPolicyChange(policy.copy(idempotencyKeyParameter = null)) },
                    label = { Text(stringResource(R.string.tool_policy_idempotency_none)) },
                )
                function.keyParameters.forEach { parameter ->
                    FilterChip(
                        selected = policy.idempotencyKeyParameter == parameter,
                        onClick = { onPolicyChange(policy.copy(idempotencyKeyParameter = parameter)) },
                        label = { Text(parameter) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PolicySwitch(
    @StringRes label: Int,
    @StringRes hint: Int,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val title = stringResource(label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Caption(stringResource(hint))
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}

@Composable
private fun FunctionDetails(function: InspectedFunction) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (function.description.isNotBlank()) Text(function.description, style = MaterialTheme.typography.bodySmall)
        function.alias?.let {
            SubHeading(R.string.tool_exposure_alias)
            Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        function.sizeChars?.let { Text(stringResource(R.string.tool_exposure_size, it), style = MaterialTheme.typography.bodySmall) }
        when (val strict = function.strict) {
            StrictStatus.NotRequested -> Unit
            StrictStatus.Eligible -> Caption(stringResource(R.string.tool_exposure_strict_eligible))
            is StrictStatus.Ineligible ->
                Text(stringResource(R.string.tool_exposure_strict_ineligible, strict.reason), style = MaterialTheme.typography.bodySmall)
        }
        if (function.warnings.isNotEmpty()) {
            SubHeading(R.string.tool_exposure_warnings)
            function.warnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        function.declarationJson?.let {
            SubHeading(R.string.tool_exposure_declaration)
            Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
internal fun Caption(
    text: String,
    color: Color = Color.Unspecified,
) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}

@Composable
internal fun SubHeading(
    @StringRes text: Int,
) {
    Text(stringResource(text), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
}

/** Whether the person can switch the function on or off for the model. */
private fun ToolAvailability.canBeOffered(): Boolean = this !is ToolAvailability.SystemDisabled && this !is ToolAvailability.Rejected

@Composable
internal fun ToolAvailability.label(): String =
    when (this) {
        ToolAvailability.Exposed -> stringResource(R.string.tool_exposure_status_exposed)
        is ToolAvailability.Excluded ->
            stringResource(
                when (reason) {
                    ExclusionReason.HIDDEN -> R.string.tool_exposure_status_hidden
                    ExclusionReason.NOT_ALLOWLISTED -> R.string.tool_exposure_status_not_allowlisted
                    ExclusionReason.DISCONNECTED -> R.string.tool_exposure_status_disconnected
                    ExclusionReason.BUDGET -> R.string.tool_exposure_status_budget
                    ExclusionReason.DATA_POLICY -> R.string.tool_exposure_status_data_policy
                },
            )
        is ToolAvailability.Rejected -> stringResource(R.string.tool_exposure_status_rejected, summary)
        ToolAvailability.SystemDisabled -> stringResource(R.string.tool_exposure_status_system_disabled)
    }

@Composable
internal fun ToolAvailability.color(): Color =
    when (this) {
        ToolAvailability.Exposed -> MaterialTheme.colorScheme.primary
        is ToolAvailability.Rejected -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
