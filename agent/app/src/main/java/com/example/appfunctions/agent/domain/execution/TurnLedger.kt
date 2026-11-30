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

import com.example.appfunctions.agent.domain.toShortFunctionName
import com.example.appfunctions.agent.llm.core.ToolOutcome

/** What the ledger says about a call that may not run. */
sealed interface Admission {
    data object Allowed : Admission

    data class Denied(
        val status: ToolOutcome,
        val reason: String,
        val message: String,
    ) : Admission
}

/**
 * What one agent turn has done so far: how many calls were made, which repeat, and what each
 * outcome was. It is the only source of the turn's closing summary, so that never claims more than
 * the recorded outcomes.
 */
class TurnLedger(
    private val limits: AgentLoopLimits,
    uncertainBefore: Set<CallKey> = emptySet(),
    private val denied: MutableSet<CallKey> = mutableSetOf(),
) {
    private data class Record(
        val callId: String,
        val functionId: String,
        val status: ToolOutcome,
    )

    private val records = mutableListOf<Record>()
    private val seenCallIds = mutableSetOf<String>()
    private val repeats = mutableMapOf<CallKey, Int>()
    private val effective = mutableMapOf<CallKey, Pair<String, Int>>()
    private var callCount = 0
    private var batch = 0
    private var rejectedRounds = 0
    private val uncertain = uncertainBefore.toMutableSet()

    /** Time spent waiting for the person, which does not count against the turn's deadline. */
    var pausedMillis = 0L
        private set

    fun addPausedTime(millis: Long) {
        pausedMillis += millis
    }

    /** Notes that a call like [key] ended without a known outcome, so running it again is not automatic. */
    fun markUncertain(key: CallKey) {
        uncertain += key
    }

    fun wasUncertain(key: CallKey): Boolean = key in uncertain

    /** Notes that the person declined a call like [key], so the model can't keep asking until they give in. */
    fun markDenied(key: CallKey) {
        denied += key
    }

    fun wasDenied(key: CallKey): Boolean = key in denied

    /** Marks the start of the calls of one assistant message. */
    fun startBatch() {
        batch++
        seenCallIds.clear()
    }

    fun admit(
        callId: String,
        key: CallKey?,
    ): Admission {
        if (!seenCallIds.add(callId)) {
            return Admission.Denied(
                ToolOutcome.REJECTED,
                ToolFailureReason.DUPLICATE_CALL_ID,
                "Another call of this message already used the id '$callId', so this one was not run.",
            )
        }
        if (++callCount > limits.maxToolCallsPerTurn) {
            return Admission.Denied(
                ToolOutcome.NOT_EXECUTED,
                ToolFailureReason.LIMIT_TOOL_CALLS,
                "This turn reached its limit of ${limits.maxToolCallsPerTurn} tool calls, so this call did not run.",
            )
        }
        if (key != null && (repeats.merge(key, 1, Int::plus) ?: 0) >= limits.maxRepeatedCalls) {
            return Admission.Denied(
                ToolOutcome.REJECTED,
                ToolFailureReason.REPEATED_CALL,
                "This exact call was already made ${limits.maxRepeatedCalls - 1} times in this turn. " +
                    "Change the arguments, use a different approach, or answer with what you have.",
            )
        }
        return Admission.Allowed
    }

    /** The earlier call of this batch that already did, or may have done, what [key] asks for. */
    fun duplicateInBatch(key: CallKey): String? = effective[key]?.takeIf { it.second == batch }?.first

    fun record(
        callId: String,
        functionId: String,
        key: CallKey?,
        sideEffecting: Boolean,
        status: ToolOutcome,
    ) {
        records += Record(callId, functionId, status)
        if (key != null && status == ToolOutcome.SUCCEEDED) uncertain -= key
        if (sideEffecting && key != null && (status == ToolOutcome.SUCCEEDED || status == ToolOutcome.UNCERTAIN)) {
            effective.putIfAbsent(key, callId to batch)
        }
    }

    /** True once [maxConsecutiveRejectedRounds] rounds in a row ran nothing at all. */
    fun endRound(statuses: List<ToolOutcome>): Boolean {
        val ranNothing = statuses.isNotEmpty() && statuses.all { it == ToolOutcome.REJECTED || it == ToolOutcome.NOT_EXECUTED }
        rejectedRounds = if (ranNothing) rejectedRounds + 1 else 0
        return rejectedRounds >= limits.maxConsecutiveRejectedRounds
    }

    /** One line per recorded call, in order, with the outcome as recorded. */
    fun summary(): String =
        records.joinToString("\n") { "- ${it.functionId.toShortFunctionName()}: ${it.status.name.lowercase().replace('_', ' ')}" }
}
