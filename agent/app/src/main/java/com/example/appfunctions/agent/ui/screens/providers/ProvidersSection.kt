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

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.providers.ProfileStatus
import com.example.appfunctions.agent.domain.providers.ProviderProfileItem
import com.example.appfunctions.agent.domain.providers.TestOutcome

/** The provider profiles in Settings: which one new conversations use, how each is doing, and the actions on them. */
@Composable
fun ProvidersSection(
    items: List<ProviderProfileItem>,
    onSelect: (String) -> Unit,
    onEdit: (String) -> Unit,
    onCheck: (String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAdd: (LlmProviderName) -> Unit,
    onRestoreDefaultGemini: () -> Unit,
    onClearCredentials: () -> Unit,
    modifier: Modifier = Modifier,
    checking: Set<String> = emptySet(),
) {
    var dialog by remember { mutableStateOf<ProvidersDialog?>(null) }
    Column(modifier = modifier) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                text = stringResource(R.string.providers_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
            )
            Text(
                text = stringResource(R.string.providers_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items.forEach { item ->
            ProviderRow(
                item = item,
                checking = item.profile.id in checking,
                onSelect = { onSelect(item.profile.id) },
                onEdit = { onEdit(item.profile.id) },
                onCheck = { onCheck(item.profile.id) },
                onDuplicate = { onDuplicate(item.profile.id) },
                onDelete = { dialog = ProvidersDialog.ConfirmDelete(item.profile.id) },
            )
        }
        TextButton(onClick = { dialog = ProvidersDialog.ChooseType }, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(stringResource(R.string.providers_add))
        }
        TextButton(onClick = { dialog = ProvidersDialog.ConfirmRestore }, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(stringResource(R.string.providers_restore_default_gemini))
        }
        TextButton(onClick = { dialog = ProvidersDialog.ConfirmClear }, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(stringResource(R.string.providers_clear_credentials), color = MaterialTheme.colorScheme.error)
        }
    }

    when (val current = dialog) {
        ProvidersDialog.ChooseType ->
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.providers_add)) },
                text = { Text(stringResource(R.string.providers_add_choose_type)) },
                confirmButton = {
                    Column {
                        LlmProviderName.entries.forEach { type ->
                            TextButton(onClick = {
                                dialog = null
                                onAdd(type)
                            }) { Text(stringResource(type.labelRes())) }
                        }
                    }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.provider_dialog_cancel)) } },
            )
        ProvidersDialog.ConfirmRestore ->
            ConfirmDialog(
                R.string.providers_restore_default_gemini,
                R.string.providers_restore_default_gemini_message,
                onDismiss = { dialog = null },
            ) {
                dialog = null
                onRestoreDefaultGemini()
            }
        is ProvidersDialog.ConfirmDelete ->
            ConfirmDialog(
                R.string.provider_editor_delete_title,
                R.string.provider_editor_delete_message,
                onDismiss = { dialog = null },
            ) {
                dialog = null
                onDelete(current.profileId)
            }
        ProvidersDialog.ConfirmClear ->
            ConfirmDialog(
                R.string.providers_clear_credentials,
                R.string.providers_clear_credentials_message,
                onDismiss = { dialog = null },
            ) {
                dialog = null
                onClearCredentials()
            }
        null -> Unit
    }
}

private sealed interface ProvidersDialog {
    data object ChooseType : ProvidersDialog

    data object ConfirmRestore : ProvidersDialog

    data object ConfirmClear : ProvidersDialog

    data class ConfirmDelete(val profileId: String) : ProvidersDialog
}

@Composable
private fun ProviderRow(
    item: ProviderProfileItem,
    checking: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onCheck: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val profile = item.profile
    val selectLabel = stringResource(R.string.providers_use_for_new_conversations, profile.displayName)
    ListItem(
        headlineContent = { Text(profile.displayName, style = MaterialTheme.typography.bodyLarge) },
        supportingContent = {
            Column {
                Text(
                    text =
                        stringResource(
                            R.string.provider_summary,
                            stringResource(profile.providerType.labelRes()),
                            profile.modelId ?: stringResource(R.string.provider_summary_no_model),
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(item.status.labelRes()),
                    style = MaterialTheme.typography.labelMedium,
                    color = item.status.color(),
                )
                LastTestLine(item.lastTest?.outcome, checking)
            }
        },
        leadingContent = {
            RadioButton(selected = item.isActive, onClick = onSelect, modifier = Modifier.semantics { contentDescription = selectLabel })
        },
        trailingContent = {
            ProviderMenu(item, checking, onEdit, onSelect, onCheck, onDuplicate, onDelete)
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(role = Role.Button, onClick = onEdit),
    )
}

@Composable
private fun ConfirmDialog(
    @StringRes title: Int,
    @StringRes message: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(message)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.provider_dialog_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.provider_dialog_cancel)) } },
    )
}

@StringRes
internal fun LlmProviderName.labelRes(): Int =
    when (this) {
        LlmProviderName.GEMINI -> R.string.provider_type_gemini
        LlmProviderName.OPENAI_COMPATIBLE -> R.string.provider_type_openai_compatible
    }

@StringRes
private fun ProfileStatus.labelRes(): Int =
    when (this) {
        ProfileStatus.READY -> R.string.provider_status_ready
        ProfileStatus.INCOMPLETE -> R.string.provider_status_incomplete
        ProfileStatus.CREDENTIAL_MISSING -> R.string.provider_status_credential_missing
    }

@Composable
private fun ProfileStatus.color(): Color =
    when (this) {
        ProfileStatus.READY -> MaterialTheme.colorScheme.primary
        ProfileStatus.INCOMPLETE -> MaterialTheme.colorScheme.tertiary
        ProfileStatus.CREDENTIAL_MISSING -> MaterialTheme.colorScheme.error
    }

@Composable
private fun LastTestLine(
    outcome: TestOutcome?,
    checking: Boolean,
) {
    val (text, color) =
        when {
            checking -> stringResource(R.string.provider_checking) to MaterialTheme.colorScheme.onSurfaceVariant
            outcome == null -> stringResource(R.string.provider_last_test_none) to MaterialTheme.colorScheme.onSurfaceVariant
            outcome == TestOutcome.PASSED -> stringResource(outcome.labelRes()) to MaterialTheme.colorScheme.primary
            outcome == TestOutcome.WARNING -> stringResource(outcome.labelRes()) to MaterialTheme.colorScheme.tertiary
            else -> stringResource(outcome.labelRes()) to MaterialTheme.colorScheme.error
        }
    Text(text = text, style = MaterialTheme.typography.labelMedium, color = color)
}

@Composable
private fun ProviderMenu(
    item: ProviderProfileItem,
    checking: Boolean,
    onEdit: () -> Unit,
    onSelect: () -> Unit,
    onCheck: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    fun act(action: () -> Unit): () -> Unit =
        {
            expanded = false
            action()
        }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.providers_actions, item.profile.displayName))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.providers_menu_edit)) }, onClick = act(onEdit))
            if (!item.isActive) {
                DropdownMenuItem(text = { Text(stringResource(R.string.providers_menu_use)) }, onClick = act(onSelect))
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.providers_menu_check)) },
                enabled = !checking,
                onClick = act(onCheck),
            )
            DropdownMenuItem(text = { Text(stringResource(R.string.provider_editor_duplicate)) }, onClick = act(onDuplicate))
            if (!item.profile.isBuiltIn) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.provider_editor_delete), color = MaterialTheme.colorScheme.error) },
                    onClick = act(onDelete),
                )
            }
        }
    }
}
