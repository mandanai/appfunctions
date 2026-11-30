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

import com.example.appfunctions.agent.domain.tools.ToolRef

enum class ConfirmationReason {
    /** The person set the function to ask first. */
    POLICY,

    /** The same call ended without a known outcome earlier, so running it again could do it twice. */
    PREVIOUS_OUTCOME_UNKNOWN,
}

/** What the person is asked to approve; [arguments] is shown to them as the agent would send it. */
data class ConfirmationRequest(
    val threadId: String,
    val callId: String,
    val ref: ToolRef,
    val arguments: String,
    val reason: ConfirmationReason,
    val timeoutMillis: Long,
)

enum class ConfirmationDecision {
    CONFIRMED,
    DENIED,

    /** Nobody answered in time, or the person left. */
    EXPIRED,
}

/** Asks the person to approve one call and suspends until they answer. */
fun interface ConfirmationGate {
    suspend fun request(request: ConfirmationRequest): ConfirmationDecision
}
