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
package com.example.appfunctions.agent.llm.transport

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import kotlin.random.Random

class RetryPolicyTest {
    private val waits = mutableListOf<Duration>()
    private val sleep: suspend (Duration) -> Unit = { waits += it }
    private val deadline = Duration.ofMinutes(5)

    private suspend fun run(
        policy: RetryPolicy = RetryPolicy(),
        decisions: List<RetryDecision<String>>,
        deadline: Duration = this.deadline,
    ): Pair<String, Int> {
        var calls = 0
        val result = retrying(policy, deadline, Random(1), sleep) { decisions[calls++] }
        return result to calls
    }

    private fun retry(
        value: String,
        retryAfter: Duration? = null,
    ) = RetryDecision.Retry(value, retryAfter)

    @Test
    fun `a first success is returned without waiting`() =
        runTest {
            val (result, calls) = run(decisions = listOf(RetryDecision.Done("ok")))
            assertEquals("ok", result)
            assertEquals(1, calls)
            assertTrue(waits.isEmpty())
        }

    @Test
    fun `attempts are bounded and the last outcome is returned`() =
        runTest {
            val (result, calls) = run(decisions = listOf(retry("a"), retry("b"), retry("c"), retry("never")))
            assertEquals("c", result)
            assertEquals(3, calls)
            assertEquals(2, waits.size)
        }

    @Test
    fun `none makes exactly one attempt`() =
        runTest {
            val (result, calls) = run(RetryPolicy.NONE, listOf(retry("a"), retry("never")))
            assertEquals("a", result)
            assertEquals(1, calls)
        }

    @Test
    fun `backoff is full jitter under an exponentially growing cap`() =
        runTest {
            val policy = RetryPolicy(maxAttempts = 6, baseDelay = Duration.ofSeconds(1), maxDelay = Duration.ofSeconds(4))
            run(policy, List(6) { retry("x") })
            assertEquals(5, waits.size)
            val caps = listOf(1_000L, 2_000L, 4_000L, 4_000L, 4_000L)
            waits.zip(caps).forEach { (wait, cap) -> assertTrue("$wait <= $cap ms", wait.toMillis() in 0..cap) }
        }

    @Test
    fun `a retry-after within the cap replaces the backoff`() =
        runTest {
            run(decisions = listOf(retry("a", Duration.ofSeconds(12)), RetryDecision.Done("ok")))
            assertEquals(listOf(Duration.ofSeconds(12)), waits)
        }

    @Test
    fun `a retry-after beyond the cap ends retrying`() =
        runTest {
            val (result, calls) = run(decisions = listOf(retry("a", Duration.ofMinutes(10)), RetryDecision.Done("never")))
            assertEquals("a", result)
            assertEquals(1, calls)
            assertTrue(waits.isEmpty())
        }

    @Test
    fun `a wait that would pass the overall deadline ends retrying`() =
        runTest {
            val (result, calls) =
                run(
                    decisions = listOf(retry("a", Duration.ofSeconds(20)), RetryDecision.Done("never")),
                    deadline = Duration.ofSeconds(10),
                )
            assertEquals("a", result)
            assertEquals(1, calls)
        }

    @Test
    fun `each attempt is told how much of the deadline is left`() =
        runTest {
            val remaining = mutableListOf<Duration>()
            retrying(RetryPolicy(), Duration.ofSeconds(100), Random(1), sleep) { info ->
                remaining += info.remaining
                RetryDecision.Done("x")
            }
            assertTrue(remaining.single() <= Duration.ofSeconds(100))
            assertTrue(remaining.single() > Duration.ofSeconds(90))
        }
}
