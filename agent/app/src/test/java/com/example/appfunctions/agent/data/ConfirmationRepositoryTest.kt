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
package com.example.appfunctions.agent.data

import com.example.appfunctions.agent.domain.execution.ConfirmationDecision
import com.example.appfunctions.agent.domain.execution.ConfirmationReason
import com.example.appfunctions.agent.domain.execution.ConfirmationRequest
import com.example.appfunctions.agent.domain.execution.ShownArgument
import com.example.appfunctions.agent.domain.tools.ClassificationSource
import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.domain.tools.ToolRef
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConfirmationRepositoryTest {
    private val repository = ConfirmationRepository()
    private val request =
        ConfirmationRequest(
            threadId = "t1",
            callId = "call",
            ref = ToolRef("com.chat", "com.chat.Fns#send"),
            risk = RiskCategory.SENSITIVE,
            source = ClassificationSource.BUNDLED,
            note = null,
            arguments = listOf(ShownArgument("to", "Alice")),
            reason = ConfirmationReason.POLICY,
            timeoutMillis = 1_000,
        )

    @Test
    fun `a confirmation waits until it is answered and then records the answer`() =
        runTest {
            val answer = async { repository.await("c1", request) }
            advanceUntilIdle()
            assertEquals(mapOf("c1" to request), repository.pending.value)

            assertTrue(repository.resolve("c1", ConfirmationDecision.DENIED))

            assertEquals(ConfirmationDecision.DENIED, answer.await())
            assertEquals(emptyMap<String, ConfirmationRequest>(), repository.pending.value)
            assertEquals(mapOf("c1" to ConfirmationDecision.DENIED), repository.decisions.value)
        }

    @Test
    fun `answering after the confirmation closed does nothing`() =
        runTest {
            val answer = async { repository.await("c1", request) }
            advanceUntilIdle()
            repository.resolve("c1", ConfirmationDecision.DENIED)
            answer.await()

            assertFalse(repository.resolve("c1", ConfirmationDecision.CONFIRMED))
            assertEquals(ConfirmationDecision.DENIED, repository.decisions.value["c1"])
        }

    @Test
    fun `answering something that is not waiting does nothing`() {
        assertFalse(repository.resolve("nope", ConfirmationDecision.CONFIRMED))
        assertEquals(emptyMap<String, ConfirmationDecision>(), repository.decisions.value)
    }

    @Test
    fun `a confirmation whose turn is cancelled is closed as expired`() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val waiting =
                launch {
                    started.complete(Unit)
                    repository.await("c1", request)
                }
            started.await()
            advanceUntilIdle()

            waiting.cancelAndJoin()

            assertEquals(emptyMap<String, ConfirmationRequest>(), repository.pending.value)
            assertEquals(ConfirmationDecision.EXPIRED, repository.decisions.value["c1"])
        }

    @Test
    fun `expiring a waiting confirmation ends it as expired`() =
        runTest {
            val answer = async { repository.await("c1", request) }
            advanceUntilIdle()

            repository.expire("c1")

            assertEquals(ConfirmationDecision.EXPIRED, answer.await())
        }
}
