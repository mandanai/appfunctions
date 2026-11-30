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

import javax.inject.Inject

/** Safeguards of one agent turn: everything from a user message to the final reply. */
data class AgentLoopLimits(
    val maxModelRounds: Int = DEFAULT_MAX_MODEL_ROUNDS,
    val maxToolCallsPerTurn: Int = DEFAULT_MAX_TOOL_CALLS,
    val maxTurnDurationMillis: Long = DEFAULT_MAX_TURN_DURATION_MILLIS,
    val toolTimeoutMillis: Long = DEFAULT_TOOL_TIMEOUT_MILLIS,
    val maxToolResultChars: Int = DEFAULT_MAX_TOOL_RESULT_CHARS,
    val maxRepeatedCalls: Int = DEFAULT_MAX_REPEATED_CALLS,
    val maxConsecutiveRejectedRounds: Int = DEFAULT_MAX_REJECTED_ROUNDS,
) {
    companion object {
        const val DEFAULT_MAX_MODEL_ROUNDS = 25
        const val DEFAULT_MAX_TOOL_CALLS = 30
        const val DEFAULT_MAX_TURN_DURATION_MILLIS = 300_000L
        const val DEFAULT_TOOL_TIMEOUT_MILLIS = 120_000L
        const val DEFAULT_MAX_TOOL_RESULT_CHARS = 16_000
        const val DEFAULT_MAX_REPEATED_CALLS = 3
        const val DEFAULT_MAX_REJECTED_ROUNDS = 2
    }
}

/** Where the orchestrator reads the limits of a turn from; read once per pending message. */
open class AgentLoopLimitsProvider
    @Inject
    constructor() {
        open suspend fun current(): AgentLoopLimits = AgentLoopLimits()
    }

/** Time that only moves forward, so a turn deadline survives wall-clock changes. */
open class TurnClock
    @Inject
    constructor() {
        open fun nowMillis(): Long = System.nanoTime() / NANOS_PER_MILLI

        private companion object {
            const val NANOS_PER_MILLI = 1_000_000L
        }
    }
