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

import com.example.appfunctions.agent.domain.tools.ClassificationSource
import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.domain.tools.ToolRef

enum class ConfirmationReason {
    /** The execution policy asks before calls of this function run. */
    POLICY,

    /** The same call ended without a known outcome earlier, so running it again could do it twice. */
    PREVIOUS_OUTCOME_UNKNOWN,
}

/** One argument exactly as it will be sent; [addedByAgent] marks one the agent filled in rather than the model. */
data class ShownArgument(
    val name: String,
    val value: String,
    val addedByAgent: Boolean = false,
)

/**
 * What the person is asked to approve. Every field comes from the agent's own records: the function's
 * identity, its locally configured classification, and the validated [arguments] the call will run with.
 * Nothing the model or the function wrote about itself is included.
 */
data class ConfirmationRequest(
    val threadId: String,
    val callId: String,
    val ref: ToolRef,
    val risk: RiskCategory,
    val source: ClassificationSource,
    val note: String?,
    val arguments: List<ShownArgument>,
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
