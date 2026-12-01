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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.domain.tools.ExecutionMode
import com.example.appfunctions.agent.domain.tools.FunctionFilter
import com.example.appfunctions.agent.domain.tools.InspectedFunction

/** Allow, ask first or block: what the agent does when the model wants to use [function]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExecutionModeControl(
    function: InspectedFunction,
    onChange: (ExecutionMode) -> Unit,
) {
    val current = function.executionMode
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        ExecutionMode.entries.forEachIndexed { index, mode ->
            SegmentedButton(
                selected = current == mode,
                onClick = { onChange(mode) },
                shape = SegmentedButtonDefaults.itemShape(index, ExecutionMode.entries.size),
                enabled = mode != ExecutionMode.ALLOW || function.canChooseAllow || current == ExecutionMode.ALLOW,
                label = { Text(stringResource(mode.labelRes())) },
            )
        }
    }
    Caption(stringResource(current.descriptionRes()))
    when {
        function.alwaysAllowed -> Caption(stringResource(R.string.tool_mode_always_allowed))
        !function.canChooseAllow -> Caption(stringResource(R.string.tool_mode_allow_unavailable))
    }
}

@StringRes
internal fun ExecutionMode.labelRes(): Int =
    when (this) {
        ExecutionMode.ALLOW -> R.string.tool_mode_allow
        ExecutionMode.ASK -> R.string.tool_mode_ask
        ExecutionMode.BLOCK -> R.string.tool_mode_block
    }

@StringRes
private fun ExecutionMode.descriptionRes(): Int =
    when (this) {
        ExecutionMode.ALLOW -> R.string.tool_mode_allow_description
        ExecutionMode.ASK -> R.string.tool_mode_ask_description
        ExecutionMode.BLOCK -> R.string.tool_mode_block_description
    }

@StringRes
private fun FunctionFilter.labelRes(): Int =
    when (this) {
        FunctionFilter.ALL -> R.string.tool_filter_all
        FunctionFilter.OFFERED -> R.string.tool_filter_offered
        FunctionFilter.BLOCKED -> R.string.tool_filter_blocked
        FunctionFilter.UNAVAILABLE -> R.string.tool_filter_unavailable
        FunctionFilter.ASKS -> R.string.tool_filter_asks
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchAndFilter(
    query: String,
    filter: FunctionFilter,
    onQueryChange: (String) -> Unit,
    onFilterChange: (FunctionFilter) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            label = { Text(stringResource(R.string.tool_search_label)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon =
                if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.tool_search_clear))
                        }
                    }
                } else {
                    null
                },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            FunctionFilter.entries.forEach { option ->
                FilterChip(
                    selected = filter == option,
                    onClick = { onFilterChange(option) },
                    label = { Text(stringResource(option.labelRes())) },
                )
            }
        }
    }
}
