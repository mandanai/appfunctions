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
    fun `a smaller context window lowers the limit`() {
        assertEquals(30_000, AgentLoopLimits().contextCharsFor(10_000))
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
