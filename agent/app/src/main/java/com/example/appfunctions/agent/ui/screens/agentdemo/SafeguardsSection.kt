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
package com.example.appfunctions.agent.ui.screens.agentdemo

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.domain.execution.AgentLoopLimits
import com.example.appfunctions.agent.domain.execution.LimitField
import com.example.appfunctions.agent.domain.execution.LimitUnit
import com.example.appfunctions.agent.domain.tools.ConfirmationRules
import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.ui.components.labelRes

/** The limits that stop an agent turn that runs too long, calls too much or grows too large. */
@Composable
fun SafeguardsSection(
    limits: AgentLoopLimits,
    onLimitChange: (LimitField, Long) -> Unit,
    onRestoreDefaults: () -> Unit,
) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            text = stringResource(R.string.settings_safeguards),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
        )
        Text(
            text = stringResource(R.string.settings_safeguards_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        LimitField.entries.forEach { field -> LimitTextField(field, field.get(limits), onLimitChange) }
        TextButton(onClick = onRestoreDefaults) { Text(stringResource(R.string.settings_safeguards_restore)) }
    }
}

@Composable
private fun LimitTextField(
    field: LimitField,
    stored: Long,
    onLimitChange: (LimitField, Long) -> Unit,
) {
    var text by remember(stored) { mutableStateOf(stored.toString()) }
    val isValid = text.toLongOrNull()?.let(field::isValid) == true
    OutlinedTextField(
        value = text,
        onValueChange = { typed ->
            text = typed
            typed.toLongOrNull()?.takeIf(field::isValid)?.let { onLimitChange(field, it) }
        },
        label = { Text(stringResource(field.labelRes())) },
        suffix = { field.unit.suffixRes()?.let { Text(stringResource(it)) } },
        isError = !isValid,
        supportingText = if (isValid) null else ({ Text(stringResource(R.string.settings_safeguards_range, field.min, field.max)) }),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}

@StringRes
private fun LimitField.labelRes(): Int =
    when (this) {
        LimitField.MODEL_ROUNDS -> R.string.settings_limit_model_rounds
        LimitField.TOOL_CALLS -> R.string.settings_limit_tool_calls
        LimitField.TURN_DURATION -> R.string.settings_limit_turn_duration
        LimitField.TOOL_TIMEOUT -> R.string.settings_limit_tool_timeout
        LimitField.TOOL_RESULT_SIZE -> R.string.settings_limit_tool_result_size
        LimitField.CONTEXT_SIZE -> R.string.settings_limit_context_size
        LimitField.REPEATED_CALLS -> R.string.settings_limit_repeated_calls
        LimitField.REFUSED_ROUNDS -> R.string.settings_limit_refused_rounds
        LimitField.CONFIRMATION_TIMEOUT -> R.string.settings_limit_confirmation_timeout
    }

@StringRes
private fun LimitUnit.suffixRes(): Int? =
    when (this) {
        LimitUnit.COUNT -> null
        LimitUnit.SECONDS -> R.string.settings_limit_unit_seconds
        LimitUnit.CHARACTERS -> R.string.settings_limit_unit_characters
    }

/** Which risk categories are asked about before a call runs; the consequential ones are shown locked on. */
@Composable
fun ConfirmationRulesSection(
    rules: ConfirmationRules,
    onRequiredChange: (RiskCategory, Boolean) -> Unit,
) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            text = stringResource(R.string.confirmation_rules_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
        )
        Text(
            text = stringResource(R.string.confirmation_rules_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        RiskCategory.entries.forEach { risk ->
            val locked = risk in ConfirmationRules.ALWAYS_CONFIRMED
            val label = stringResource(risk.labelRes())
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                    if (locked) {
                        Text(
                            stringResource(R.string.confirmation_rules_always),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Switch(
                    checked = rules.requires(risk),
                    onCheckedChange = { onRequiredChange(risk, it) },
                    enabled = !locked,
                    modifier = Modifier.semantics { contentDescription = label },
                )
            }
        }
    }
}
