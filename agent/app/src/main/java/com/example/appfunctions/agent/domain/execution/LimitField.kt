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

/**
 * One limit as the person edits it: [min] and [max] are in the field's own [unit], which is what they
 * type. A limit can't be turned off, because the bounds keep every safeguard in force.
 */
enum class LimitField(
    val min: Long,
    val max: Long,
    val unit: LimitUnit,
) {
    MODEL_ROUNDS(1, 200, LimitUnit.COUNT) {
        override fun get(limits: AgentLoopLimits) = limits.maxModelRounds.toLong()

        override fun set(
            limits: AgentLoopLimits,
            value: Long,
        ) = limits.copy(maxModelRounds = clamp(value).toInt())
    },
    TOOL_CALLS(1, 500, LimitUnit.COUNT) {
        override fun get(limits: AgentLoopLimits) = limits.maxToolCallsPerTurn.toLong()

        override fun set(
            limits: AgentLoopLimits,
            value: Long,
        ) = limits.copy(maxToolCallsPerTurn = clamp(value).toInt())
    },
    TURN_DURATION(10, 3_600, LimitUnit.SECONDS) {
        override fun get(limits: AgentLoopLimits) = limits.maxTurnDurationMillis / MILLIS

        override fun set(
            limits: AgentLoopLimits,
            value: Long,
        ) = limits.copy(maxTurnDurationMillis = clamp(value) * MILLIS)
    },
    TOOL_TIMEOUT(5, 1_800, LimitUnit.SECONDS) {
        override fun get(limits: AgentLoopLimits) = limits.toolTimeoutMillis / MILLIS

        override fun set(
            limits: AgentLoopLimits,
            value: Long,
        ) = limits.copy(toolTimeoutMillis = clamp(value) * MILLIS)
    },
    TOOL_RESULT_SIZE(500, 200_000, LimitUnit.CHARACTERS) {
        override fun get(limits: AgentLoopLimits) = limits.maxToolResultChars.toLong()

        override fun set(
            limits: AgentLoopLimits,
            value: Long,
        ) = limits.copy(maxToolResultChars = clamp(value).toInt())
    },
    CONTEXT_SIZE(5_000, 4_000_000, LimitUnit.CHARACTERS) {
        override fun get(limits: AgentLoopLimits) = limits.maxContextChars.toLong()

        override fun set(
            limits: AgentLoopLimits,
            value: Long,
        ) = limits.copy(maxContextChars = clamp(value).toInt())
    },
    REPEATED_CALLS(2, 20, LimitUnit.COUNT) {
        override fun get(limits: AgentLoopLimits) = limits.maxRepeatedCalls.toLong()

        override fun set(
            limits: AgentLoopLimits,
            value: Long,
        ) = limits.copy(maxRepeatedCalls = clamp(value).toInt())
    },
    REFUSED_ROUNDS(1, 20, LimitUnit.COUNT) {
        override fun get(limits: AgentLoopLimits) = limits.maxConsecutiveRejectedRounds.toLong()

        override fun set(
            limits: AgentLoopLimits,
            value: Long,
        ) = limits.copy(maxConsecutiveRejectedRounds = clamp(value).toInt())
    },
    CONFIRMATION_TIMEOUT(10, 3_600, LimitUnit.SECONDS) {
        override fun get(limits: AgentLoopLimits) = limits.confirmationTimeoutMillis / MILLIS

        override fun set(
            limits: AgentLoopLimits,
            value: Long,
        ) = limits.copy(confirmationTimeoutMillis = clamp(value) * MILLIS)
    },
    ;

    /** The value of this limit in [unit]. */
    abstract fun get(limits: AgentLoopLimits): Long

    /** [limits] with this limit set to [value] in [unit], brought within [min] and [max]. */
    abstract fun set(
        limits: AgentLoopLimits,
        value: Long,
    ): AgentLoopLimits

    fun isValid(value: Long): Boolean = value in min..max

    protected fun clamp(value: Long): Long = value.coerceIn(min, max)

    private companion object {
        const val MILLIS = 1000L
    }
}

enum class LimitUnit { COUNT, SECONDS, CHARACTERS }
