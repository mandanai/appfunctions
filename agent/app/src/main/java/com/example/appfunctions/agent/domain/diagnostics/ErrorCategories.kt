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
package com.example.appfunctions.agent.domain.diagnostics

import com.example.appfunctions.agent.domain.execution.ToolFailureReason
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.NetworkFailureKind

fun LlmError.toDiagnosticCategory(): DiagnosticErrorCategory =
    when (this) {
        is LlmError.NotConfigured -> DiagnosticErrorCategory.CONFIGURATION
        is LlmError.Authentication -> DiagnosticErrorCategory.AUTHENTICATION
        is LlmError.RateLimited -> DiagnosticErrorCategory.RATE_LIMITED
        is LlmError.InvalidRequest -> DiagnosticErrorCategory.INVALID_REQUEST
        is LlmError.Server -> DiagnosticErrorCategory.SERVER
        is LlmError.Network ->
            when (kind) {
                NetworkFailureKind.DNS -> DiagnosticErrorCategory.NETWORK_DNS
                NetworkFailureKind.TLS -> DiagnosticErrorCategory.NETWORK_TLS
                NetworkFailureKind.CONNECT -> DiagnosticErrorCategory.NETWORK_CONNECT
                NetworkFailureKind.SOCKET_TIMEOUT, NetworkFailureKind.REQUEST_TIMEOUT -> DiagnosticErrorCategory.NETWORK_TIMEOUT
                NetworkFailureKind.OTHER -> DiagnosticErrorCategory.NETWORK_OTHER
            }
        is LlmError.Unsupported -> DiagnosticErrorCategory.UNSUPPORTED
        is LlmError.MalformedResponse -> DiagnosticErrorCategory.MALFORMED_RESPONSE
    }

/** The category of a call that did not succeed, from its [ToolFailureReason] code; null when it is not a failure. */
fun toolFailureCategory(reason: String?): DiagnosticErrorCategory? =
    when (reason) {
        null, ToolFailureReason.AWAITING_USER, ToolFailureReason.TURN_HANDED_TO_USER -> null
        ToolFailureReason.UNKNOWN_FUNCTION,
        ToolFailureReason.INVALID_ARGUMENTS,
        ToolFailureReason.NOT_PERMITTED,
        ToolFailureReason.REPEATED_CALL,
        ToolFailureReason.DUPLICATE_EXECUTION,
        ToolFailureReason.DUPLICATE_CALL_ID,
        -> DiagnosticErrorCategory.TOOL_VALIDATION
        ToolFailureReason.LIMIT_TOOL_CALLS -> DiagnosticErrorCategory.TURN_LIMIT
        ToolFailureReason.TIMEOUT -> DiagnosticErrorCategory.TOOL_TIMEOUT
        ToolFailureReason.USER_DENIED -> DiagnosticErrorCategory.USER_DENIED
        ToolFailureReason.CONFIRMATION_EXPIRED, ToolFailureReason.CONFIRMATION_UNAVAILABLE -> DiagnosticErrorCategory.CONFIRMATION_EXPIRED
        ToolFailureReason.CANCELLED, ToolFailureReason.INTERRUPTED -> DiagnosticErrorCategory.CANCELLED
        else -> DiagnosticErrorCategory.TOOL_EXECUTION
    }
