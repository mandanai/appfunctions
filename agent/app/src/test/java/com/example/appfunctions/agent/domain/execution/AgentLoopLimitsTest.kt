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

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentLoopLimitsTest {
    @Test
    fun `without a context window the setting applies`() {
        assertEquals(400_000, AgentLoopLimits().contextCharsFor(null))
    }

    @Test
    fun `a smaller context window lowers the limit by a safety margin and the reply reserve`() {
        // (10_000 * 75% - 4_096 reserved) * 3 characters a token
        assertEquals(10_212, AgentLoopLimits().contextCharsFor(10_000))
    }

    @Test
    fun `the reply the profile asks for is reserved instead of the default`() {
        assertEquals(19_500, AgentLoopLimits().contextCharsFor(10_000, reservedOutputTokens = 1_000))
    }

    @Test
    fun `a window too small for its reserve still leaves a usable floor`() {
        assertEquals(AgentLoopLimits.MIN_CONTEXT_CHARS, AgentLoopLimits().contextCharsFor(2_000))
    }

    @Test
    fun `a profile budget replaces the setting as the cap`() {
        assertEquals(60_000, AgentLoopLimits().contextCharsFor(null, contextBudgetTokens = 20_000))
        assertEquals(900_000, AgentLoopLimits().contextCharsFor(null, contextBudgetTokens = 300_000))
    }

    @Test
    fun `a profile budget never lifts a smaller window limit`() {
        assertEquals(10_212, AgentLoopLimits().contextCharsFor(10_000, contextBudgetTokens = 300_000))
    }

    @Test
    fun `a larger context window never raises the limit above the setting`() {
        assertEquals(400_000, AgentLoopLimits().contextCharsFor(1_000_000))
        assertEquals(1_000, AgentLoopLimits(maxContextChars = 1_000).contextCharsFor(10_000))
    }

    @Test
    fun `a huge window does not overflow`() {
        assertEquals(400_000, AgentLoopLimits().contextCharsFor(Int.MAX_VALUE))
    }

    @Test
    fun `every field keeps what a person types within its bounds`() {
        LimitField.entries.forEach { field ->
            val tooSmall = field.get(field.set(AgentLoopLimits(), field.min - 1))
            val tooLarge = field.get(field.set(AgentLoopLimits(), field.max + 1))

            assertEquals(field.name, field.min, tooSmall)
            assertEquals(field.name, field.max, tooLarge)
        }
    }

    @Test
    fun `the defaults are within the bounds of every field`() {
        LimitField.entries.forEach { field ->
            assertEquals(field.name, true, field.isValid(field.get(AgentLoopLimits())))
        }
    }

    @Test
    fun `durations are edited in seconds and stored in milliseconds`() {
        val limits = LimitField.TURN_DURATION.set(AgentLoopLimits(), 90)

        assertEquals(90_000L, limits.maxTurnDurationMillis)
        assertEquals(90L, LimitField.TURN_DURATION.get(limits))
    }

    @Test
    fun `validated brings a stored value that disables a safeguard back within bounds`() {
        val stored = AgentLoopLimits(maxModelRounds = 0, maxToolCallsPerTurn = Int.MAX_VALUE, maxRepeatedCalls = 1)

        val limits = stored.validated()

        assertEquals(1, limits.maxModelRounds)
        assertEquals(500, limits.maxToolCallsPerTurn)
        assertEquals(2, limits.maxRepeatedCalls)
    }
}
