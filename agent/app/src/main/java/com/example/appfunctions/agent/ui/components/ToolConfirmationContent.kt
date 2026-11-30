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
package com.example.appfunctions.agent.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.domain.execution.ConfirmationReason
import com.example.appfunctions.agent.domain.execution.ConfirmationRequest
import com.example.appfunctions.agent.domain.toShortFunctionName
import com.example.appfunctions.agent.domain.tools.ClassificationSource
import com.example.appfunctions.agent.domain.tools.RiskCategory

@StringRes
fun RiskCategory.labelRes(): Int =
    when (this) {
        RiskCategory.READ_ONLY -> R.string.risk_read_only
        RiskCategory.STATE_CHANGING -> R.string.risk_state_changing
        RiskCategory.SENSITIVE -> R.string.risk_sensitive
        RiskCategory.DESTRUCTIVE -> R.string.risk_destructive
        RiskCategory.UNKNOWN -> R.string.risk_unknown
    }

@StringRes
fun RiskCategory.effectRes(): Int =
    when (this) {
        RiskCategory.READ_ONLY -> R.string.risk_effect_read_only
        RiskCategory.STATE_CHANGING -> R.string.risk_effect_state_changing
        RiskCategory.SENSITIVE -> R.string.risk_effect_sensitive
        RiskCategory.DESTRUCTIVE -> R.string.risk_effect_destructive
        RiskCategory.UNKNOWN -> R.string.risk_effect_unknown
    }

@StringRes
fun ClassificationSource.labelRes(): Int =
    when (this) {
        ClassificationSource.AGENT -> R.string.tool_policy_source_agent
        ClassificationSource.USER -> R.string.tool_policy_source_user
        ClassificationSource.BUNDLED -> R.string.tool_policy_source_bundled
        ClassificationSource.NONE -> R.string.tool_policy_source_none
    }

/**
 * What the person is asked to approve. Everything shown comes from the agent's own records of the call
 * (the function's identity, its local classification and the arguments it will run with) and is drawn as
 * plain text, so nothing the model or the app wrote can restyle it or pass for part of it.
 */
@Composable
fun ToolConfirmationContent(
    request: ConfirmationRequest,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val appLabel =
        remember(request.ref.packageName) {
            runCatching {
                val packageManager = context.packageManager
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(request.ref.packageName, 0)).toString()
            }.getOrNull()
        }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (request.reason == ConfirmationReason.PREVIOUS_OUTCOME_UNKNOWN) {
            Text(
                text = stringResource(R.string.confirmation_dialog_retry_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Field(R.string.confirmation_dialog_app) {
            if (appLabel != null) Text(appLabel, style = MaterialTheme.typography.bodyLarge)
            Text(request.ref.packageName, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        Field(R.string.confirmation_dialog_function) {
            Text(request.ref.functionId, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        Field(R.string.confirmation_dialog_action) {
            Text(request.ref.functionId.toShortFunctionName(), style = MaterialTheme.typography.bodyLarge)
            request.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
        Field(R.string.confirmation_dialog_arguments) {
            if (request.arguments.isEmpty()) {
                Text(stringResource(R.string.confirmation_dialog_no_arguments), style = MaterialTheme.typography.bodyMedium)
            }
            request.arguments.forEach { argument ->
                Text(argument.name, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Text(argument.value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                if (argument.addedByAgent) {
                    Text(
                        stringResource(R.string.confirmation_dialog_added_by_agent),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Field(R.string.confirmation_dialog_risk) {
            Text(
                stringResource(request.risk.labelRes()),
                style = MaterialTheme.typography.bodyLarge,
                color = if (request.risk.isSevere()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                stringResource(request.source.labelRes()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Field(R.string.confirmation_dialog_effect) {
            Text(stringResource(request.risk.effectRes()), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun RiskCategory.isSevere() = this == RiskCategory.DESTRUCTIVE || this == RiskCategory.SENSITIVE || this == RiskCategory.UNKNOWN

@Composable
private fun Field(
    @StringRes label: Int,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        content()
    }
}
