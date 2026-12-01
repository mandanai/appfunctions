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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.domain.policy.AppDataRow
import com.example.appfunctions.agent.domain.policy.DataSharingState
import com.example.appfunctions.agent.domain.policy.InternalToolRow
import com.example.appfunctions.agent.domain.policy.MetadataLevel
import com.example.appfunctions.agent.domain.policy.ResultLevel
import com.example.appfunctions.agent.ui.theme.AppFunctionsAgentTheme

/** Stateful composable for the data-sharing screen. */
@Composable
fun DataSharingPolicyScreen(
    onBack: () -> Unit,
    viewModel: DataSharingPolicyViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    DataSharingPolicyScreenContent(
        uiState = uiState,
        onBack = onBack,
        onMetadataChange = viewModel::onMetadataChange,
        onResultsChange = viewModel::onResultsChange,
        onInternalToolChange = viewModel::onInternalToolChange,
    )
}

/** Stateless composable for the data-sharing screen. */
@Composable
fun DataSharingPolicyScreenContent(
    uiState: DataSharingState,
    onBack: () -> Unit,
    onMetadataChange: (String, MetadataLevel) -> Unit = { _, _ -> },
    onResultsChange: (String, ResultLevel) -> Unit = { _, _ -> },
    onInternalToolChange: (String, Boolean) -> Unit = { _, _ -> },
) {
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
                    contentDescription = stringResource(R.string.data_sharing_back),
                    modifier = Modifier.clickable(role = Role.Button) { onBack() },
                )
                Spacer(modifier = Modifier.width(16.dp))
                Text(text = stringResource(R.string.data_sharing_title), style = MaterialTheme.typography.headlineMedium)
            }
        },
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(paddingValues).padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "intro") {
                Text(
                    text = stringResource(R.string.data_sharing_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item(key = "apps-title") { SectionTitle(R.string.data_sharing_apps) }
            if (uiState.apps.isEmpty()) {
                item(
                    key = "apps-empty",
                ) { Text(stringResource(R.string.data_sharing_no_apps), style = MaterialTheme.typography.bodyMedium) }
            }
            items(uiState.apps, key = { "app-${it.packageName}" }) { app ->
                AppRow(app, onMetadataChange, onResultsChange)
            }
            item(key = "tools-title") { SectionTitle(R.string.data_sharing_agent_tools) }
            items(uiState.internalTools, key = { "tool-${it.functionId}" }) { tool ->
                InternalToolSwitch(tool, onInternalToolChange)
            }
        }
    }
}

@Composable
private fun SectionTitle(titleRes: Int) {
    Text(
        text = stringResource(titleRes),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp).semantics { heading() },
    )
}

@Composable
private fun AppRow(
    app: AppDataRow,
    onMetadataChange: (String, MetadataLevel) -> Unit,
    onResultsChange: (String, ResultLevel) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(text = app.packageName, style = MaterialTheme.typography.bodyLarge)
        LevelPicker(
            label = R.string.data_sharing_metadata,
            levels = MetadataLevel.entries,
            selected = app.metadata,
            floor = app.metadataFloor,
            name = { it.labelRes() },
            onSelected = { onMetadataChange(app.packageName, it) },
        )
        LevelPicker(
            label = R.string.data_sharing_results,
            levels = ResultLevel.entries,
            selected = app.results,
            floor = app.resultsFloor,
            name = { it.labelRes() },
            onSelected = { onResultsChange(app.packageName, it) },
        )
    }
}

/** A choice among [levels]; those below the shipped [floor] are shown but can't be picked. */
@Composable
private fun <T : Comparable<T>> LevelPicker(
    label: Int,
    levels: List<T>,
    selected: T,
    floor: T,
    name: (T) -> Int,
    onSelected: (T) -> Unit,
) {
    Text(
        text = stringResource(label),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        levels.forEachIndexed { index, level ->
            SegmentedButton(
                selected = level == selected,
                onClick = { onSelected(level) },
                enabled = level >= floor,
                shape = SegmentedButtonDefaults.itemShape(index, levels.size),
                label = { Text(stringResource(name(level))) },
            )
        }
    }
}

@Composable
private fun InternalToolSwitch(
    tool: InternalToolRow,
    onChange: (String, Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .toggleable(value = tool.enabled, enabled = !tool.lockedOff, role = Role.Switch) { onChange(tool.functionId, it) },
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(tool.nameRes()), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = stringResource(if (tool.lockedOff) R.string.data_sharing_locked else tool.descriptionRes()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(16.dp))
        Switch(checked = tool.enabled, onCheckedChange = null, enabled = !tool.lockedOff)
    }
}

private fun MetadataLevel.labelRes(): Int =
    when (this) {
        MetadataLevel.FULL -> R.string.data_sharing_metadata_full
        MetadataLevel.MINIMAL -> R.string.data_sharing_metadata_minimal
        MetadataLevel.NONE -> R.string.data_sharing_metadata_none
    }

private fun ResultLevel.labelRes(): Int =
    when (this) {
        ResultLevel.FULL -> R.string.data_sharing_results_full
        ResultLevel.REDACTED -> R.string.data_sharing_results_redacted
        ResultLevel.STATUS_ONLY -> R.string.data_sharing_results_status
    }

private fun InternalToolRow.nameRes(): Int =
    when (functionId) {
        "getCurrentLocation" -> R.string.data_sharing_tool_location
        "geocodeAddress" -> R.string.data_sharing_tool_geocode
        else -> R.string.data_sharing_tool_image
    }

private fun InternalToolRow.descriptionRes(): Int =
    when (functionId) {
        "getCurrentLocation" -> R.string.data_sharing_tool_location_description
        "geocodeAddress" -> R.string.data_sharing_tool_geocode_description
        else -> R.string.data_sharing_tool_image_description
    }

@Preview(showBackground = true)
@Composable
private fun DataSharingPolicyScreenPreview() {
    AppFunctionsAgentTheme {
        DataSharingPolicyScreenContent(
            uiState =
                DataSharingState(
                    apps =
                        listOf(
                            AppDataRow(
                                "com.example.notes",
                                MetadataLevel.MINIMAL,
                                ResultLevel.REDACTED,
                                MetadataLevel.MINIMAL,
                                ResultLevel.FULL,
                            ),
                            AppDataRow("com.example.chat", MetadataLevel.FULL, ResultLevel.FULL, MetadataLevel.FULL, ResultLevel.FULL),
                        ),
                    internalTools =
                        listOf(
                            InternalToolRow("getCurrentLocation", enabled = true, lockedOff = false),
                            InternalToolRow("geocodeAddress", enabled = false, lockedOff = false),
                            InternalToolRow("generateImage", enabled = false, lockedOff = true),
                        ),
                ),
            onBack = {},
        )
    }
}
