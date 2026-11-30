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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.ui.common.toUiText

/** What the editor does with its custom headers; each secret row is edited like the API key, never read back. */
data class HeaderRowsActions(
    val onChange: (List<HeaderRow>) -> Unit,
    val onToggleReveal: (Long) -> Unit,
)

@Composable
internal fun HeaderRowsEditor(
    rows: List<HeaderRow>,
    revealed: Set<Long>,
    errors: List<String>,
    actions: HeaderRowsActions,
) {
    Text(
        text = stringResource(R.string.provider_headers_title),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 8.dp),
    )
    StatusText(R.string.provider_headers_description)
    if (rows.isEmpty()) StatusText(R.string.provider_headers_empty)
    rows.forEach { row ->
        HeaderRowEditor(
            row = row,
            revealed = row.key in revealed,
            onChange = { changed -> actions.onChange(rows.map { if (it.key == row.key) changed else it }) },
            onRemove = { actions.onChange(rows.filterNot { it.key == row.key }) },
            onToggleReveal = { actions.onToggleReveal(row.key) },
        )
    }
    errors.forEach { Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    OutlinedButton(
        onClick = { actions.onChange(rows + HeaderRow(key = (rows.maxOfOrNull { it.key } ?: 0L) + 1L)) },
        modifier = Modifier.padding(bottom = 8.dp),
    ) {
        Icon(Icons.Default.Add, contentDescription = null)
        Text(stringResource(R.string.provider_header_add), modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun HeaderRowEditor(
    row: HeaderRow,
    revealed: Boolean,
    onChange: (HeaderRow) -> Unit,
    onRemove: () -> Unit,
    onToggleReveal: () -> Unit,
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Column(modifier = Modifier.padding(12.dp)) {
            EditorTextField(
                value = row.name,
                onValueChange = { onChange(row.renamed(it)) },
                label = R.string.provider_header_name,
            )
            HeaderValue(row, revealed, onChange, onToggleReveal)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier =
                        Modifier.toggleable(value = row.secret, role = Role.Switch, onValueChange = { onChange(row.withSecret(it)) }),
                ) {
                    Switch(checked = row.secret, onCheckedChange = null)
                    Text(stringResource(R.string.provider_header_secret), style = MaterialTheme.typography.bodyMedium)
                }
                IconButton(onClick = onRemove) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription =
                            if (row.name.isBlank()) {
                                stringResource(R.string.provider_header_remove)
                            } else {
                                stringResource(R.string.provider_header_remove_named, row.name.trim())
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun HeaderValue(
    row: HeaderRow,
    revealed: Boolean,
    onChange: (HeaderRow) -> Unit,
    onToggleReveal: () -> Unit,
) {
    val hasStored = row.hasStoredValue
    when {
        !row.secret ->
            EditorTextField(value = row.value, onValueChange = { onChange(row.copy(value = it)) }, label = R.string.provider_header_value)
        row.cleared -> {
            StatusText(R.string.provider_header_value_will_clear)
            TextButton(onClick = { onChange(row.copy(cleared = false)) }) { Text(stringResource(R.string.provider_credential_keep)) }
        }
        hasStored && !row.replacing -> {
            StatusText(R.string.provider_header_value_stored)
            Row {
                TextButton(onClick = { onChange(row.copy(replacing = true)) }) {
                    Text(stringResource(R.string.provider_credential_replace))
                }
                TextButton(onClick = { onChange(row.copy(cleared = true, value = "")) }) {
                    Text(stringResource(R.string.provider_credential_clear))
                }
            }
        }
        else -> {
            EditorTextField(
                value = row.value,
                onValueChange = { onChange(row.copy(value = it)) },
                label = R.string.provider_header_value,
                secret = true,
                reveal = revealed,
                onToggleReveal = onToggleReveal,
            )
            if (hasStored) {
                TextButton(onClick = { onChange(row.copy(value = "", replacing = false)) }) {
                    Text(stringResource(R.string.provider_credential_keep))
                }
            }
        }
    }
}

/** The model ID field: type any ID, or pick from the models the server offered once the person asked for them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelField(
    value: String,
    onValueChange: (String) -> Unit,
    modelList: ModelListUiState,
    onLoadModels: () -> Unit,
    showLoadButton: Boolean,
) {
    val models = (modelList as? ModelListUiState.Loaded)?.models.orEmpty()
    var expanded by remember { mutableStateOf(false) }
    val shown =
        remember(models, value) {
            val matching = models.filter { it.contains(value.trim(), ignoreCase = true) }
            (matching.ifEmpty { models }).take(MAX_SHOWN_MODELS)
        }
    ExposedDropdownMenuBox(
        expanded = expanded && shown.isNotEmpty(),
        onExpandedChange = { expanded = it },
        modifier = Modifier.padding(bottom = 8.dp),
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {
                onValueChange(it)
                expanded = true
            },
            label = { Text(stringResource(R.string.provider_field_model)) },
            singleLine = true,
            trailingIcon = { if (models.isNotEmpty()) ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable, enabled = true),
        )
        ExposedDropdownMenu(expanded = expanded && shown.isNotEmpty(), onDismissRequest = { expanded = false }) {
            shown.forEach { model ->
                DropdownMenuItem(
                    text = { Text(model) },
                    onClick = {
                        onValueChange(model)
                        expanded = false
                    },
                )
            }
        }
    }
    if (showLoadButton) {
        OutlinedButton(onClick = onLoadModels, enabled = modelList != ModelListUiState.Loading) {
            Text(
                stringResource(
                    if (modelList == ModelListUiState.Loading) R.string.provider_models_loading else R.string.provider_models_load,
                ),
            )
        }
        val (message, isError) = modelList.message()
        if (message != null) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
        } else {
            StatusText(R.string.provider_models_note)
        }
    }
}

@Composable
private fun ModelListUiState.message(): Pair<String?, Boolean> =
    when (this) {
        ModelListUiState.Idle, ModelListUiState.Loading -> null to false
        is ModelListUiState.Loaded ->
            (
                if (models.isEmpty()) {
                    stringResource(
                        R.string.provider_models_none,
                    )
                } else {
                    stringResource(R.string.provider_models_found, models.size)
                }
            ) to false
        ModelListUiState.Unsupported -> stringResource(R.string.provider_models_unsupported) to false
        ModelListUiState.Invalid -> stringResource(R.string.provider_models_invalid) to true
        is ModelListUiState.Failed -> stringResource(R.string.provider_models_failed, error.toUiText().resolve()) to true
    }

private const val MAX_SHOWN_MODELS = 100
