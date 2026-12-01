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
package com.example.appfunctions.agent.ui.screens.diagnostics

import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticErrorCategory
import com.example.appfunctions.agent.domain.diagnostics.RunKind
import com.example.appfunctions.agent.domain.diagnostics.RunStatus
import com.example.appfunctions.agent.domain.diagnostics.TraceEvent
import com.example.appfunctions.agent.domain.diagnostics.TraceEventType
import java.util.Date

@StringRes
internal fun RunStatus.labelRes(): Int =
    when (this) {
        RunStatus.IN_PROGRESS -> R.string.diagnostics_status_in_progress
        RunStatus.SUCCEEDED -> R.string.diagnostics_status_succeeded
        RunStatus.FAILED -> R.string.diagnostics_status_failed
        RunStatus.STOPPED_LIMIT -> R.string.diagnostics_status_stopped_limit
        RunStatus.ALL_CALLS_REFUSED -> R.string.diagnostics_status_all_calls_refused
        RunStatus.HANDED_TO_USER -> R.string.diagnostics_status_handed_to_user
        RunStatus.CANCELLED -> R.string.diagnostics_status_cancelled
        RunStatus.PROVIDER_UNAVAILABLE -> R.string.diagnostics_status_provider_unavailable
        RunStatus.INTERRUPTED -> R.string.diagnostics_status_interrupted
    }

@StringRes
internal fun RunKind.labelRes(): Int =
    when (this) {
        RunKind.CHAT -> R.string.diagnostics_kind_chat
        RunKind.LIVE -> R.string.diagnostics_kind_live
    }

@StringRes
internal fun DiagnosticErrorCategory.labelRes(): Int =
    when (this) {
        DiagnosticErrorCategory.CONFIGURATION -> R.string.diagnostics_error_configuration
        DiagnosticErrorCategory.AUTHENTICATION -> R.string.diagnostics_error_authentication
        DiagnosticErrorCategory.RATE_LIMITED -> R.string.diagnostics_error_rate_limited
        DiagnosticErrorCategory.INVALID_REQUEST -> R.string.diagnostics_error_invalid_request
        DiagnosticErrorCategory.SERVER -> R.string.diagnostics_error_server
        DiagnosticErrorCategory.NETWORK_DNS -> R.string.diagnostics_error_network_dns
        DiagnosticErrorCategory.NETWORK_TLS -> R.string.diagnostics_error_network_tls
        DiagnosticErrorCategory.NETWORK_CONNECT -> R.string.diagnostics_error_network_connect
        DiagnosticErrorCategory.NETWORK_TIMEOUT -> R.string.diagnostics_error_network_timeout
        DiagnosticErrorCategory.NETWORK_OTHER -> R.string.diagnostics_error_network_other
        DiagnosticErrorCategory.UNSUPPORTED -> R.string.diagnostics_error_unsupported
        DiagnosticErrorCategory.MALFORMED_RESPONSE -> R.string.diagnostics_error_malformed_response
        DiagnosticErrorCategory.TOOL_VALIDATION -> R.string.diagnostics_error_tool_validation
        DiagnosticErrorCategory.TOOL_EXECUTION -> R.string.diagnostics_error_tool_execution
        DiagnosticErrorCategory.TOOL_TIMEOUT -> R.string.diagnostics_error_tool_timeout
        DiagnosticErrorCategory.USER_DENIED -> R.string.diagnostics_error_user_denied
        DiagnosticErrorCategory.CONFIRMATION_EXPIRED -> R.string.diagnostics_error_confirmation_expired
        DiagnosticErrorCategory.TURN_LIMIT -> R.string.diagnostics_error_turn_limit
        DiagnosticErrorCategory.OUTPUT_TRUNCATED -> R.string.diagnostics_error_output_truncated
        DiagnosticErrorCategory.CANCELLED -> R.string.diagnostics_error_cancelled
        DiagnosticErrorCategory.UNEXPECTED -> R.string.diagnostics_error_unexpected
    }

@StringRes
internal fun TraceEventType.labelRes(): Int =
    when (this) {
        TraceEventType.MESSAGE_RECEIVED -> R.string.diagnostics_event_message_received
        TraceEventType.DISCOVERY_COMPLETED -> R.string.diagnostics_event_discovery_completed
        TraceEventType.TOOL_SCHEMA_GENERATED -> R.string.diagnostics_event_tool_schema_generated
        TraceEventType.LLM_REQUEST_STARTED -> R.string.diagnostics_event_llm_request_started
        TraceEventType.LLM_RESPONSE_RECEIVED -> R.string.diagnostics_event_llm_response_received
        TraceEventType.LLM_REQUEST_FAILED -> R.string.diagnostics_event_llm_request_failed
        TraceEventType.TOOL_CALL_VALIDATED -> R.string.diagnostics_event_tool_call_validated
        TraceEventType.TOOL_CALL_REJECTED -> R.string.diagnostics_event_tool_call_rejected
        TraceEventType.CONFIRMATION_REQUESTED -> R.string.diagnostics_event_confirmation_requested
        TraceEventType.CONFIRMATION_RESOLVED -> R.string.diagnostics_event_confirmation_resolved
        TraceEventType.APPFUNCTION_EXECUTION_STARTED -> R.string.diagnostics_event_execution_started
        TraceEventType.APPFUNCTION_EXECUTION_COMPLETED -> R.string.diagnostics_event_execution_completed
        TraceEventType.TOOL_RESULTS_SUBMITTED -> R.string.diagnostics_event_tool_results_submitted
        TraceEventType.FINAL_RESPONSE_RECEIVED -> R.string.diagnostics_event_final_response
        TraceEventType.RUN_ENDED -> R.string.diagnostics_event_run_ended
    }

/** The label of a capability name from `CapabilityFlags`, or the name itself for one a newer version recorded. */
@StringRes
internal fun capabilityLabelRes(name: String): Int? =
    when (name) {
        "TOOL_CALLING" -> R.string.diagnostics_capability_tool_calling
        "MULTIPLE_TOOL_CALLS" -> R.string.diagnostics_capability_multiple_tool_calls
        "PARALLEL_TOOL_CALLS" -> R.string.diagnostics_capability_parallel_tool_calls
        "STREAMING" -> R.string.diagnostics_capability_streaming
        "MODEL_DISCOVERY" -> R.string.diagnostics_capability_model_discovery
        "STRICT_TOOL_SCHEMAS" -> R.string.diagnostics_capability_strict_tool_schemas
        "REASONING_EFFORT" -> R.string.diagnostics_capability_reasoning_effort
        "OUTPUT_LIMIT" -> R.string.diagnostics_capability_output_limit
        "IMAGES_IN_TOOL_RESULTS" -> R.string.diagnostics_capability_images_in_tool_results
        else -> null
    }

@StringRes
internal fun confirmationLabelRes(decision: String?): Int? =
    when (decision) {
        "CONFIRMED" -> R.string.diagnostics_confirmation_confirmed
        "DENIED" -> R.string.diagnostics_confirmation_denied
        "EXPIRED" -> R.string.diagnostics_confirmation_expired
        null -> null
        else -> R.string.diagnostics_confirmation_unavailable
    }

@Composable
internal fun formatDuration(millis: Long): String =
    if (millis < MILLIS_PER_SECOND) {
        stringResource(R.string.diagnostics_duration_ms, millis)
    } else {
        stringResource(R.string.diagnostics_duration_s, millis / MILLIS_PER_SECOND.toDouble())
    }

/** A short description of [event] beyond its name: what its numbers and codes say, from closed sets only. */
@Composable
internal fun eventDetail(event: TraceEvent): String? {
    val parts =
        listOfNotNull(
            event.functionId,
            event.durationMillis?.let { formatDuration(it) },
            event.httpStatus?.let { stringResource(R.string.diagnostics_http, it) },
            event.attempts?.takeIf { it > 1 }?.let { stringResource(R.string.diagnostics_attempts, it) },
            event.totalTokens?.let { stringResource(R.string.diagnostics_request_tokens, it) },
            event.errorCategory?.let { stringResource(it.labelRes()) },
            confirmationLabelRes(event.status.takeIf { event.type == TraceEventType.CONFIRMATION_RESOLVED })?.let { stringResource(it) },
            event.status?.takeIf { event.type == TraceEventType.APPFUNCTION_EXECUTION_COMPLETED }?.lowercase()?.replace('_', ' '),
        )
    return parts.joinToString(" · ").ifEmpty { null }
}

/** Formats [epochMillis] for the person's locale and time zone. */
@Composable
internal fun rememberTimestampFormatter(): (Long) -> String {
    val context = LocalContext.current
    return { epochMillis ->
        val date = Date(epochMillis)
        DateFormat.getMediumDateFormat(context).format(date) + " " + DateFormat.getTimeFormat(context).format(date)
    }
}

private const val MILLIS_PER_SECOND = 1_000L
