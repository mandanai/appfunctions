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

import com.example.appfunctions.agent.data.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import javax.inject.Inject

/** Safeguards of one agent turn: everything from a user message to the final reply. */
@Serializable
data class AgentLoopLimits(
    val maxModelRounds: Int = DEFAULT_MAX_MODEL_ROUNDS,
    val maxToolCallsPerTurn: Int = DEFAULT_MAX_TOOL_CALLS,
    val maxTurnDurationMillis: Long = DEFAULT_MAX_TURN_DURATION_MILLIS,
    val toolTimeoutMillis: Long = DEFAULT_TOOL_TIMEOUT_MILLIS,
    val maxToolResultChars: Int = DEFAULT_MAX_TOOL_RESULT_CHARS,
    val maxContextChars: Int = DEFAULT_MAX_CONTEXT_CHARS,
    val maxRepeatedCalls: Int = DEFAULT_MAX_REPEATED_CALLS,
    val maxConsecutiveRejectedRounds: Int = DEFAULT_MAX_REJECTED_ROUNDS,
    val confirmationTimeoutMillis: Long = DEFAULT_CONFIRMATION_TIMEOUT_MILLIS,
) {
    /**
     * The size limit of one request, in the weighted units of `ContextBudget`. It is the profile's own budget
     * (or else the setting), cut further to [SAFE_WINDOW_PERCENT] of the context window less room for the reply,
     * so an advertised window is never taken as space a request may fill.
     */
    fun contextCharsFor(
        contextWindowTokens: Int?,
        contextBudgetTokens: Int? = null,
        reservedOutputTokens: Int? = null,
    ): Int {
        val cap = contextBudgetTokens?.let { it.toLong() * CHARS_PER_TOKEN } ?: maxContextChars.toLong()
        val windowChars =
            contextWindowTokens?.let {
                val usable = it.toLong() * SAFE_WINDOW_PERCENT / PERCENT - (reservedOutputTokens ?: DEFAULT_OUTPUT_RESERVE_TOKENS)
                (usable * CHARS_PER_TOKEN).coerceAtLeast(MIN_CONTEXT_CHARS.toLong())
            }
        return minOf(cap, windowChars ?: Long.MAX_VALUE).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /** These limits with every value brought within what [LimitField] allows, so a stored or typed value can't disable a safeguard. */
    fun validated(): AgentLoopLimits = LimitField.entries.fold(this) { limits, field -> field.set(limits, field.get(limits)) }

    companion object {
        /** Deliberately below the usual four characters a token, so a request is cut early rather than refused. */
        const val CHARS_PER_TOKEN = 3
        const val SAFE_WINDOW_PERCENT = 75L
        const val PERCENT = 100L
        const val DEFAULT_OUTPUT_RESERVE_TOKENS = 4_096
        const val MIN_CONTEXT_CHARS = 5_000
        const val DEFAULT_MAX_MODEL_ROUNDS = 25
        const val DEFAULT_MAX_TOOL_CALLS = 30
        const val DEFAULT_MAX_TURN_DURATION_MILLIS = 300_000L
        const val DEFAULT_TOOL_TIMEOUT_MILLIS = 120_000L
        const val DEFAULT_MAX_TOOL_RESULT_CHARS = 16_000
        const val DEFAULT_MAX_CONTEXT_CHARS = 400_000
        const val DEFAULT_MAX_REPEATED_CALLS = 3
        const val DEFAULT_MAX_REJECTED_ROUNDS = 2
        const val DEFAULT_CONFIRMATION_TIMEOUT_MILLIS = 300_000L
    }
}

/** Where the orchestrators read the limits of a turn from; read once per pending message. */
fun interface AgentLoopLimitsProvider {
    suspend fun current(): AgentLoopLimits
}

/** The limits the person set in Settings. */
class SettingsAgentLoopLimitsProvider
    @Inject
    constructor(private val settingsRepository: SettingsRepository) : AgentLoopLimitsProvider {
        override suspend fun current(): AgentLoopLimits = settingsRepository.agentLoopLimits.first()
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
