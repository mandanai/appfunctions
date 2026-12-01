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
package com.example.appfunctions.agent.domain.execution

import com.example.appfunctions.agent.domain.ToolOutput
import com.example.appfunctions.agent.llm.core.ToolOutcome
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Machine-readable reasons a call did not succeed. */
object ToolFailureReason {
    const val UNKNOWN_FUNCTION = "unknown_function"
    const val TRUNCATED_OUTPUT = "truncated_output"
    const val INVALID_ARGUMENTS = "invalid_arguments"
    const val EXECUTION_ERROR = "execution_error"
    const val SKIPPED_AFTER_ERROR = "skipped_after_error"
    const val TURN_HANDED_TO_USER = "turn_handed_to_user"
    const val INTERRUPTED = "interrupted"
    const val NOT_PERMITTED = "not_permitted"
    const val REPEATED_CALL = "repeated_call"
    const val DUPLICATE_EXECUTION = "duplicate_execution"
    const val DUPLICATE_CALL_ID = "duplicate_call_id"
    const val LIMIT_TOOL_CALLS = "limit_tool_calls"
    const val AWAITING_USER = "awaiting_user"
    const val TIMEOUT = "timeout"
    const val CANCELLED = "cancelled"
    const val JOURNAL_UNAVAILABLE = "journal_unavailable"
    const val USER_DENIED = "user_denied"
    const val CONFIRMATION_EXPIRED = "confirmation_expired"
    const val CONFIRMATION_UNAVAILABLE = "confirmation_unavailable"
}

/**
 * Builds the tool-role content for every outcome but a plain success, whose content is the
 * function's own JSON. The status tells the model whether the action took effect.
 */
object ToolResultEnvelope {
    private const val RETRY_UNCERTAIN = "do_not_retry_without_user_confirmation"

    fun content(
        status: ToolOutcome,
        reason: String,
        message: String,
    ): String =
        buildJsonObject {
            put("status", status.wireName())
            put(
                "error",
                buildJsonObject {
                    put("code", reason)
                    put("message", message)
                },
            )
            if (status == ToolOutcome.UNCERTAIN) put("retry", RETRY_UNCERTAIN)
        }.toString()

    fun output(
        functionId: String,
        callId: String,
        status: ToolOutcome,
        reason: String,
        message: String,
        packageName: String? = null,
    ) = ToolOutput(
        functionId = functionId,
        callId = callId,
        result = content(status, reason, message),
        packageName = packageName,
        status = status,
        reason = reason,
    )

    /** For a call that never started, so nothing it describes happened. */
    fun notExecuted(
        functionId: String,
        callId: String,
        reason: String,
        message: String,
        packageName: String? = null,
    ) = output(functionId, callId, ToolOutcome.NOT_EXECUTED, reason, message, packageName)

    private fun ToolOutcome.wireName(): String = name.lowercase()
}
