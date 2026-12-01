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

enum class RunKind { CHAT, LIVE }

enum class RunStatus {
    IN_PROGRESS,
    SUCCEEDED,
    FAILED,
    STOPPED_LIMIT,
    ALL_CALLS_REFUSED,
    HANDED_TO_USER,
    CANCELLED,
    PROVIDER_UNAVAILABLE,

    /** The process ended while the run was still going. */
    INTERRUPTED,
}

/** Why a request or call failed, as a closed set: never the message, which may hold other people's data. */
enum class DiagnosticErrorCategory {
    CONFIGURATION,
    AUTHENTICATION,
    RATE_LIMITED,
    INVALID_REQUEST,
    SERVER,
    NETWORK_DNS,
    NETWORK_TLS,
    NETWORK_CONNECT,
    NETWORK_TIMEOUT,
    NETWORK_OTHER,
    UNSUPPORTED,
    MALFORMED_RESPONSE,
    TOOL_VALIDATION,
    TOOL_EXECUTION,
    TOOL_TIMEOUT,
    USER_DENIED,
    CONFIRMATION_EXPIRED,
    TURN_LIMIT,
    OUTPUT_TRUNCATED,
    CANCELLED,
    UNEXPECTED,
}

/** How a run ended: the status and, when something went wrong, why. */
data class RunOutcome(
    val status: RunStatus,
    val category: DiagnosticErrorCategory? = null,
)

enum class TraceEventType {
    MESSAGE_RECEIVED,
    DISCOVERY_COMPLETED,
    TOOL_SCHEMA_GENERATED,
    LLM_REQUEST_STARTED,
    LLM_RESPONSE_RECEIVED,
    LLM_REQUEST_FAILED,
    TOOL_CALL_VALIDATED,
    TOOL_CALL_REJECTED,
    CONFIRMATION_REQUESTED,
    CONFIRMATION_RESOLVED,
    APPFUNCTION_EXECUTION_STARTED,
    APPFUNCTION_EXECUTION_COMPLETED,
    TOOL_RESULTS_SUBMITTED,
    FINAL_RESPONSE_RECEIVED,
    RUN_ENDED,
}

enum class SchemaReason { INITIAL, BUDGET_FALLBACK, DISCOVERED }

/**
 * One step of a run. Only numbers, identifiers and codes from closed sets go in here; message text,
 * arguments, results and error messages never do. The meaning of the optional fields depends on [type],
 * see the factory functions in [TraceEvents].
 */
data class TraceEvent(
    val type: TraceEventType,
    /** Set by the [TraceHandle] when it records the event. */
    val elapsedMillis: Long = 0,
    val durationMillis: Long? = null,
    val functionId: String? = null,
    val callId: String? = null,
    val httpStatus: Int? = null,
    val attempts: Int? = null,
    val count: Int? = null,
    val promptTokens: Int? = null,
    val completionTokens: Int? = null,
    val totalTokens: Int? = null,
    /** An outcome, decision or finish reason, from an enum of ours. */
    val status: String? = null,
    /** A machine-readable code such as a `ToolFailureReason`. */
    val reason: String? = null,
    val errorCategory: DiagnosticErrorCategory? = null,
    val detail: String? = null,
)

/** What a run was talking to. */
data class RunProvider(
    val providerType: String,
    val modelId: String?,
    val endpoint: String,
    val capabilities: List<String>,
)

/** A run as the list shows it. Aggregated from its events when it ends. */
data class RunSummary(
    val correlationId: String,
    val threadId: String,
    val messageId: String?,
    val kind: RunKind,
    val startedAtEpochMillis: Long,
    val provider: RunProvider?,
    val status: RunStatus,
    val errorCategory: DiagnosticErrorCategory?,
    val iterations: Int,
    val toolCallCount: Int,
    val totalDurationMillis: Long,
    /** Without the time spent waiting for the person to confirm calls. */
    val activeDurationMillis: Long,
    val promptTokens: Int,
    val completionTokens: Int,
    val totalTokens: Int,
    val eventsTruncated: Boolean,
)

data class DiagnosticRun(
    val summary: RunSummary,
    val events: List<TraceEvent>,
)
