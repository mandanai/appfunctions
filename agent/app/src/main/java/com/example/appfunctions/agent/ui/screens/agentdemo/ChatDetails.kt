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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.domain.chat.ToolCallRecord
import com.example.appfunctions.agent.domain.chat.ToolCallState
import com.example.appfunctions.agent.domain.chat.TurnStats
import com.example.appfunctions.agent.domain.toShortFunctionName
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.text.NumberFormat

private const val COLLAPSED_LINES = 6
private const val MAX_CARD_WIDTH_DP = 640
private val PRETTY = Json { prettyPrint = true }

/**
 * A call the model made to a tool, with its status and how long it took. Its arguments and result open on
 * demand, since they are the app's own data and can be long. [agentBusy] tells a call still running from one
 * that was cut short, as both have no result.
 */
@Composable
fun ToolCallCard(
    record: ToolCallRecord,
    appLabel: String,
    agentBusy: Boolean,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable(record.callId) { mutableStateOf(false) }
    val running = record.state == ToolCallState.PENDING && agentBusy
    val statusLabel = stringResource(record.statusLabelRes(running))
    val name = record.functionId?.toShortFunctionName() ?: record.wireName
    val duration = record.durationMillis?.let { formatDuration(it) }
    val description = stringResource(R.string.tool_call_description, name, appLabel, statusLabel)
    val toggleLabel = stringResource(if (expanded) R.string.tool_call_hide_details else R.string.tool_call_show_details)
    val expandedState = stringResource(if (expanded) R.string.state_expanded else R.string.state_collapsed)

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.padding(vertical = 4.dp, horizontal = 2.dp).widthIn(max = MAX_CARD_WIDTH_DP.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClickLabel = toggleLabel, role = Role.Button) { expanded = !expanded }
                        .semantics(mergeDescendants = true) {
                            contentDescription = listOfNotNull(description, duration).joinToString(", ")
                            stateDescription = expandedState
                        },
            ) {
                StateIcon(record.state, running)
                Column(modifier = Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(appLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(statusLabel, style = MaterialTheme.typography.labelMedium, color = record.state.color(running))
                }
                duration?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
            }
            if (expanded) ToolCallDetails(record)
        }
    }
}

@Composable
private fun StateIcon(
    state: ToolCallState,
    running: Boolean,
) {
    if (running) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        return
    }
    Icon(
        imageVector = state.icon(),
        contentDescription = null,
        tint = state.color(running = false),
        modifier = Modifier.size(24.dp),
    )
}

@Composable
private fun ToolCallDetails(record: ToolCallRecord) {
    Column(modifier = Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DetailBlock(
            R.string.tool_call_arguments,
            record.arguments.prettyOrRaw().takeUnless {
                it == "{}"
            },
            emptyRes = R.string.tool_call_no_arguments,
        )
        record.result?.let { DetailBlock(R.string.tool_call_result, it.prettyOrRaw(), emptyRes = null) }
        if (record.imageCount > 0) {
            Text(stringResource(R.string.tool_call_images, record.imageCount), style = MaterialTheme.typography.bodySmall)
        }
        record.reason?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun DetailBlock(
    @StringRes title: Int,
    text: String?,
    @StringRes emptyRes: Int?,
) {
    var showAll by rememberSaveable(title, text) { mutableStateOf(false) }
    Text(stringResource(title), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    if (text == null) {
        emptyRes?.let {
            Text(
                stringResource(it),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    val long = text.lines().size > COLLAPSED_LINES
    SelectionContainer {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            maxLines = if (showAll) Int.MAX_VALUE else COLLAPSED_LINES,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (long) {
        TextButton(onClick = { showAll = !showAll }) {
            Text(stringResource(if (showAll) R.string.tool_call_show_less else R.string.tool_call_show_all))
        }
    }
}

/** What a turn cost, in one quiet line under its last message; nothing is shown for what the provider didn't report. */
@Composable
fun TurnFooter(
    stats: TurnStats,
    modifier: Modifier = Modifier,
) {
    val format = remember { NumberFormat.getIntegerInstance() }
    val parts = mutableListOf<String>()
    stats.durationMillis?.let { parts += formatDuration(it) }
    val prompt = stats.promptTokens?.let(format::format)
    val completion = stats.completionTokens?.let(format::format)
    val total = stats.totalTokens?.let(format::format)
    when {
        total != null && prompt != null && completion != null ->
            parts +=
                stringResource(
                    R.string.turn_footer_tokens,
                    total,
                    prompt,
                    completion,
                )
        total != null -> parts += stringResource(R.string.turn_footer_tokens_total, total)
        prompt != null && completion != null -> parts += stringResource(R.string.turn_footer_tokens_split, prompt, completion)
    }
    if (parts.isEmpty()) return
    Text(
        text = parts.joinToString(" · "),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 4.dp, top = 2.dp),
    )
}

@Composable
internal fun formatDuration(millis: Long): String =
    if (millis < 1_000) {
        stringResource(R.string.tool_call_duration_ms, NumberFormat.getIntegerInstance().format(millis))
    } else {
        val seconds = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(millis / 1_000.0)
        stringResource(R.string.tool_call_duration_s, seconds)
    }

/** Pretty-prints JSON, and leaves anything else as it came. */
private fun String.prettyOrRaw(): String =
    try {
        PRETTY.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(this))
    } catch (e: SerializationException) {
        this
    } catch (e: IllegalArgumentException) {
        this
    }

@StringRes
private fun ToolCallRecord.statusLabelRes(running: Boolean): Int =
    when (state) {
        ToolCallState.PENDING -> if (running) R.string.tool_call_status_running else R.string.tool_call_status_interrupted
        ToolCallState.SUCCEEDED -> R.string.tool_call_status_succeeded
        ToolCallState.FAILED -> R.string.tool_call_status_failed
        ToolCallState.NOT_EXECUTED -> R.string.tool_call_status_not_executed
        ToolCallState.UNCERTAIN -> R.string.tool_call_status_uncertain
        ToolCallState.REJECTED -> R.string.tool_call_status_rejected
    }

private fun ToolCallState.icon(): ImageVector =
    when (this) {
        ToolCallState.SUCCEEDED -> Icons.Default.CheckCircle
        ToolCallState.FAILED -> Icons.Default.Error
        ToolCallState.UNCERTAIN, ToolCallState.PENDING -> Icons.Default.Warning
        ToolCallState.REJECTED -> Icons.Default.Block
        ToolCallState.NOT_EXECUTED -> Icons.Default.RemoveCircleOutline
    }

@Composable
private fun ToolCallState.color(running: Boolean): Color =
    when {
        running -> MaterialTheme.colorScheme.onSurfaceVariant
        this == ToolCallState.SUCCEEDED -> MaterialTheme.colorScheme.primary
        this == ToolCallState.FAILED -> MaterialTheme.colorScheme.error
        this == ToolCallState.UNCERTAIN || this == ToolCallState.PENDING -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
