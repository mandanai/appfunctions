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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.domain.execution.ConfirmationDecision
import com.example.appfunctions.agent.domain.execution.ConfirmationRequest
import kotlinx.coroutines.delay

/** How long the buttons stay disabled after a request appears, so a tap meant for the screen behind can't answer it. */
private const val ANSWER_DELAY_MILLIS = 500L

/**
 * Asks the person to approve or reject one call. It can't be dismissed by tapping outside, and going
 * back rejects. It is keyed by [confirmationId], so a new request starts with its buttons disabled again.
 * [onAllowAlways] approves the call and every later one to the same function; null leaves the choice out.
 */
@Composable
fun ToolConfirmationDialog(
    confirmationId: String,
    request: ConfirmationRequest,
    onAnswer: (ConfirmationDecision) -> Unit,
    onAllowAlways: (() -> Unit)? = null,
) {
    var answerable by remember(confirmationId) { mutableStateOf(false) }
    LaunchedEffect(confirmationId) {
        delay(ANSWER_DELAY_MILLIS)
        answerable = true
    }
    AlertDialog(
        onDismissRequest = { onAnswer(ConfirmationDecision.DENIED) },
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.confirmation_dialog_title)) },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                ToolConfirmationContent(request = request)
                if (onAllowAlways != null) {
                    Text(
                        text = stringResource(R.string.confirmation_allow_always_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onAllowAlways != null) {
                    TextButton(onClick = onAllowAlways, enabled = answerable) {
                        Text(stringResource(R.string.agent_demo_confirmation_allow_always))
                    }
                }
                Button(onClick = { onAnswer(ConfirmationDecision.CONFIRMED) }, enabled = answerable) {
                    Text(stringResource(R.string.agent_demo_confirmation_allow))
                }
            }
        },
        dismissButton = {
            OutlinedButton(onClick = { onAnswer(ConfirmationDecision.DENIED) }) {
                Text(stringResource(R.string.agent_demo_confirmation_deny))
            }
        },
    )
}
