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

import android.content.ClipData
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.data.AgentInternalTools
import com.example.appfunctions.agent.domain.tools.ExecutionMode
import com.example.appfunctions.agent.domain.tools.InspectedFunction
import com.example.appfunctions.agent.domain.tools.SchemaRow
import com.example.appfunctions.agent.domain.tools.SchemaType
import com.example.appfunctions.agent.domain.tools.StrictStatus
import com.example.appfunctions.agent.domain.tools.ToolPolicy
import com.example.appfunctions.agent.domain.tools.ToolRef
import kotlinx.coroutines.launch

/** What the person does on the function detail screen, so the content can be previewed and tested without a ViewModel. */
data class FunctionDetailActions(
    val onBack: () -> Unit = {},
    val onDialectChange: (ToolDialect) -> Unit = {},
    val onExecutionModeChange: (ExecutionMode) -> Unit = {},
    val onPolicyChange: (ToolPolicy) -> Unit = {},
    val onPolicyClear: () -> Unit = {},
    val onTestFunction: (ToolRef) -> Unit = {},
)

@Composable
fun FunctionDetailScreen(
    onBack: () -> Unit,
    onTestFunction: (ToolRef) -> Unit,
    viewModel: FunctionDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    FunctionDetailContent(
        state = state,
        actions =
            FunctionDetailActions(
                onBack = onBack,
                onDialectChange = viewModel::onDialectChange,
                onExecutionModeChange = viewModel::onExecutionModeChange,
                onPolicyChange = viewModel::onPolicyChange,
                onPolicyClear = viewModel::onPolicyClear,
                onTestFunction = onTestFunction,
            ),
    )
}

@Composable
fun FunctionDetailContent(
    state: FunctionDetailUiState,
    actions: FunctionDetailActions,
) {
    Scaffold(
        containerColor = Color.Unspecified,
        topBar = {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp)) {
                IconButton(onClick = actions.onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.tool_exposure_back))
                }
                Text(
                    text = state.function?.ref?.functionId?.substringAfterLast('#') ?: stringResource(R.string.function_detail_title),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics { heading() },
                )
            }
        },
    ) { padding ->
        when (state.phase) {
            DetailPhase.LOADING ->
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            DetailPhase.NOT_FOUND ->
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.function_detail_not_found), style = MaterialTheme.typography.bodyLarge)
                }
            DetailPhase.READY ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) { Sections(state, requireNotNull(state.function), actions) }
        }
    }
}

@Composable
private fun Sections(
    state: FunctionDetailUiState,
    function: InspectedFunction,
    actions: FunctionDetailActions,
) {
    val isAgentTool = function.ref.packageName == AgentInternalTools.INTERNAL_TOOL_PACKAGE
    Summary(state, function)
    if (!isAgentTool) {
        Heading(R.string.function_detail_behavior)
        PolicyControls(function, actions.onPolicyChange, actions.onPolicyClear, actions.onExecutionModeChange)
    }
    Heading(R.string.function_detail_parameters)
    if (state.parameters.isEmpty()) {
        Text(stringResource(R.string.function_detail_no_parameters), style = MaterialTheme.typography.bodyMedium)
    } else {
        state.parameters.forEach { SchemaRowView(it) }
    }
    state.returns?.let { Returns(it) }
    Heading(R.string.function_detail_schema_preview)
    SchemaPreview(state, actions.onDialectChange)
    if (!isAgentTool) {
        HorizontalDivider(modifier = Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Heading(R.string.function_detail_manual_test)
        Text(stringResource(R.string.function_detail_manual_test_note), style = MaterialTheme.typography.bodyMedium)
        Button(onClick = { actions.onTestFunction(function.ref) }, modifier = Modifier.padding(bottom = 24.dp)) {
            Text(stringResource(R.string.function_detail_manual_test_button))
        }
    }
}

@Composable
private fun Summary(
    state: FunctionDetailUiState,
    function: InspectedFunction,
) {
    if (function.description.isNotBlank()) Text(function.description, style = MaterialTheme.typography.bodyLarge)
    Labeled(R.string.function_detail_app, "${state.appLabel} (${function.ref.packageName})")
    Labeled(R.string.function_detail_id, function.ref.functionId, monospace = true)
    state.schemaLabel?.let { Labeled(R.string.function_detail_schema, it, monospace = true) }
    function.alias?.let { Labeled(R.string.tool_exposure_alias, it, monospace = true) }
    function.sizeChars?.let { Text(stringResource(R.string.tool_exposure_size, it), style = MaterialTheme.typography.bodySmall) }
    Text(function.availability.label(), style = MaterialTheme.typography.bodyMedium, color = function.availability.color())
    when (val strict = function.strict) {
        StrictStatus.NotRequested -> Unit
        StrictStatus.Eligible -> Caption(stringResource(R.string.tool_exposure_strict_eligible))
        is StrictStatus.Ineligible -> Caption(stringResource(R.string.tool_exposure_strict_ineligible, strict.reason))
    }
    if (function.warnings.isNotEmpty()) {
        SubHeading(R.string.tool_exposure_warnings)
        function.warnings.forEach { Caption(it) }
    }
}

@Composable
private fun Labeled(
    @StringRes label: Int,
    value: String,
    monospace: Boolean = false,
) {
    Column {
        SubHeading(label)
        SelectionContainer {
            Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = if (monospace) FontFamily.Monospace else null)
        }
    }
}

@Composable
private fun Heading(
    @StringRes title: Int,
) {
    Text(
        text = stringResource(title),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp).semantics { heading() },
    )
}

@Composable
private fun SchemaRowView(row: SchemaRow) {
    val name = row.name ?: stringResource(R.string.function_schema_items)
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = (row.depth * INDENT_DP).dp, top = 4.dp).semantics(mergeDescendants = true) {},
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
            Text(row.typeLabel(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val flags =
            listOfNotNull(
                stringResource(if (row.required) R.string.function_schema_required else R.string.function_schema_optional),
                stringResource(R.string.function_schema_nullable).takeIf { row.nullable },
                stringResource(R.string.function_schema_file).takeIf { row.isFileReference },
            )
        Caption(flags.joinToString(" · "))
        if (row.enumValues.isNotEmpty()) Caption(stringResource(R.string.function_schema_one_of, row.enumValues.joinToString()))
        if (row.description.isNotBlank()) Caption(row.description)
    }
}

@Composable
private fun SchemaRow.typeLabel(): String =
    when (type) {
        SchemaType.STRING -> stringResource(R.string.function_schema_string)
        SchemaType.INTEGER -> stringResource(R.string.function_schema_integer, bits ?: 0)
        SchemaType.NUMBER -> stringResource(R.string.function_schema_number, bits ?: 0)
        SchemaType.BOOLEAN -> stringResource(R.string.function_schema_boolean)
        SchemaType.ARRAY -> stringResource(R.string.function_schema_array)
        SchemaType.OBJECT -> stringResource(R.string.function_schema_object)
    }

@Composable
private fun Returns(returns: ReturnsInfo) {
    Heading(R.string.function_detail_returns)
    if (returns.description.isNotBlank()) Text(returns.description, style = MaterialTheme.typography.bodyMedium)
    returns.note?.let { Caption(it) }
    returns.rows.forEach { SchemaRowView(it) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SchemaPreview(
    state: FunctionDetailUiState,
    onDialectChange: (ToolDialect) -> Unit,
) {
    val json = state.shownJson
    if (json == null) {
        Text(stringResource(R.string.function_detail_no_declaration), style = MaterialTheme.typography.bodyMedium)
        return
    }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val label = stringResource(R.string.function_detail_schema_preview)
    Row(verticalAlignment = Alignment.CenterVertically) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
            ToolDialect.entries.forEachIndexed { index, dialect ->
                SegmentedButton(
                    selected = state.dialect == dialect,
                    onClick = { onDialectChange(dialect) },
                    shape = SegmentedButtonDefaults.itemShape(index, ToolDialect.entries.size),
                    label = { Text(stringResource(dialect.labelRes())) },
                )
            }
        }
        IconButton(onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, json))) } }) {
            Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.function_detail_copy_schema))
        }
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = MaterialTheme.shapes.medium) {
        SelectionContainer {
            Text(
                text = json,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.fillMaxWidth().widthIn(max = MAX_JSON_WIDTH_DP.dp).padding(12.dp),
            )
        }
    }
}

@StringRes
private fun ToolDialect.labelRes(): Int =
    when (this) {
        ToolDialect.OPENAI -> R.string.function_detail_dialect_openai
        ToolDialect.GEMINI -> R.string.function_detail_dialect_gemini
    }

private const val INDENT_DP = 16
private const val MAX_JSON_WIDTH_DP = 720
