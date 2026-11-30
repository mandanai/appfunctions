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
import com.example.appfunctions.agent.domain.tools.ToolSchema
import com.example.appfunctions.agent.llm.core.ToolOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolArgumentValidatorTest {
    private val schema =
        ToolSchema.Obj(
            properties =
                mapOf(
                    "title" to ToolSchema.Str(),
                    "count" to ToolSchema.Integer(),
                    "ratio" to ToolSchema.Num(),
                    "pinned" to ToolSchema.Bool(),
                    "kind" to ToolSchema.Str(enumValues = listOf("a", "b")),
                    "tags" to ToolSchema.Arr(ToolSchema.Str()),
                    "note" to ToolSchema.Str(nullable = true),
                ),
            required = listOf("title"),
        )

    @Test
    fun `a call that matches the schema has no problems`() {
        val problems = ToolArgumentValidator.validate(schema, mapOf("title" to "t", "count" to 3L, "ratio" to 1L, "tags" to listOf("x")))

        assertTrue(problems.isEmpty())
    }

    @Test
    fun `a missing required parameter is named`() {
        assertEquals(listOf("'title' is required"), ToolArgumentValidator.validate(schema, emptyMap()))
    }

    @Test
    fun `a parameter the function does not declare is rejected rather than silently dropped`() {
        val problems = ToolArgumentValidator.validate(schema, mapOf("title" to "t", "priority" to "high"))

        assertEquals(1, problems.size)
        assertTrue(problems.single().startsWith("'priority' is not a parameter"))
    }

    @Test
    fun `wrong types and enum values are reported with the parameter`() {
        val problems =
            ToolArgumentValidator.validate(
                schema,
                mapOf("title" to 5L, "count" to 1.5, "pinned" to "yes", "kind" to "c", "tags" to listOf(1L)),
            )

        assertEquals(
            listOf(
                "'title' must be a string",
                "'count' must be an integer",
                "'pinned' must be true or false",
                "'kind' must be one of a, b",
                "'tags[0]' must be a string",
            ),
            problems,
        )
    }

    @Test
    fun `a whole number sent as a double is an integer`() {
        assertTrue(ToolArgumentValidator.validate(schema, mapOf("title" to "t", "count" to 2.0)).isEmpty())
    }

    @Test
    fun `call keys compare arguments as values, not as text`() {
        val ref = ToolRef("p", "f")

        assertEquals(CallKey.of(ref, mapOf("a" to 1L, "b" to "x")), CallKey.of(ref, mapOf("b" to "x", "a" to 1.0)))
        assertEquals(CallKey.of(ref, mapOf("a" to 1L)), CallKey.of(ref, mapOf("a" to 1L, "gone" to null)))
        assertNotEquals(CallKey.of(ref, mapOf("a" to 1L)), CallKey.of(ref, mapOf("a" to 2L)))
        assertNotEquals(CallKey.of(ref, mapOf("a" to "1")), CallKey.of(ref, mapOf("a" to 1L)))
    }

    @Test
    fun `an absent optional parameter is not a problem`() {
        assertNull(ToolArgumentValidator.validate(schema, mapOf("title" to "t", "note" to null)).firstOrNull())
    }
}

class TurnLedgerTest {
    private val key = CallKey.of(ToolRef("p", "f"), mapOf("a" to 1L))

    @Test
    fun `a call is denied once the turn reached its call cap`() {
        val ledger = TurnLedger(AgentLoopLimits(maxToolCallsPerTurn = 2))
        ledger.startBatch()

        assertEquals(Admission.Allowed, ledger.admit("c1", null))
        assertEquals(Admission.Allowed, ledger.admit("c2", null))
        val denied = ledger.admit("c3", null) as Admission.Denied
        assertEquals(ToolOutcome.NOT_EXECUTED, denied.status)
        assertEquals(ToolFailureReason.LIMIT_TOOL_CALLS, denied.reason)
    }

    @Test
    fun `the same call is refused the maxRepeatedCalls-th time`() {
        val ledger = TurnLedger(AgentLoopLimits(maxRepeatedCalls = 3))

        repeat(2) {
            ledger.startBatch()
            assertEquals(Admission.Allowed, ledger.admit("c$it", key))
        }
        ledger.startBatch()
        val denied = ledger.admit("c9", key) as Admission.Denied
        assertEquals(ToolFailureReason.REPEATED_CALL, denied.reason)
        assertEquals(ToolOutcome.REJECTED, denied.status)
    }

    @Test
    fun `a call id used twice in one message is run once`() {
        val ledger = TurnLedger(AgentLoopLimits())
        ledger.startBatch()
        ledger.admit("c1", null)

        assertEquals(ToolFailureReason.DUPLICATE_CALL_ID, (ledger.admit("c1", null) as Admission.Denied).reason)
    }

    @Test
    fun `a side effect that already succeeded or may have happened is a duplicate within the batch only`() {
        val ledger = TurnLedger(AgentLoopLimits())
        ledger.startBatch()
        ledger.record("c1", "f", key, sideEffecting = true, status = ToolOutcome.SUCCEEDED)

        assertEquals("c1", ledger.duplicateInBatch(key))
        ledger.startBatch()
        assertNull(ledger.duplicateInBatch(key))
    }

    @Test
    fun `a failed call does not make its retry a duplicate`() {
        val ledger = TurnLedger(AgentLoopLimits())
        ledger.startBatch()
        ledger.record("c1", "f", key, sideEffecting = true, status = ToolOutcome.FAILED)

        assertNull(ledger.duplicateInBatch(key))
    }

    @Test
    fun `rounds that ran nothing in a row trip the guard and a round that ran something resets it`() {
        val ledger = TurnLedger(AgentLoopLimits(maxConsecutiveRejectedRounds = 2))

        assertEquals(false, ledger.endRound(listOf(ToolOutcome.REJECTED)))
        assertEquals(false, ledger.endRound(listOf(ToolOutcome.SUCCEEDED, ToolOutcome.REJECTED)))
        assertEquals(false, ledger.endRound(listOf(ToolOutcome.REJECTED)))
        assertEquals(true, ledger.endRound(listOf(ToolOutcome.NOT_EXECUTED, ToolOutcome.REJECTED)))
    }

    @Test
    fun `the summary lists the recorded outcomes and nothing else`() {
        val ledger = TurnLedger(AgentLoopLimits())
        ledger.startBatch()
        ledger.record("c1", "pkg.Notes#createNote", key, true, ToolOutcome.SUCCEEDED)
        ledger.record("c2", "pkg.Notes#sendNote", null, true, ToolOutcome.NOT_EXECUTED)

        assertEquals("- createNote: succeeded\n- sendNote: not executed", ledger.summary())
    }
}
