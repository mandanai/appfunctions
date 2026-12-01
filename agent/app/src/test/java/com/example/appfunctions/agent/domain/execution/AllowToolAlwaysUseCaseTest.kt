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

import com.example.appfunctions.agent.data.ConfirmationRepository
import com.example.appfunctions.agent.data.SettingsRepository
import com.example.appfunctions.agent.domain.tools.ClassificationSource
import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.ui.screens.agentdemo.FakeSettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AllowToolAlwaysUseCaseTest {
    private val ref = ToolRef("com.chat", "com.chat.Fns#send")
    private val confirmations = ConfirmationRepository()
    private val settings = FakeSettingsRepository()

    private fun request(reason: ConfirmationReason = ConfirmationReason.POLICY) =
        ConfirmationRequest(
            threadId = "t1",
            callId = "call",
            ref = ref,
            risk = RiskCategory.SENSITIVE,
            source = ClassificationSource.NONE,
            note = null,
            arguments = emptyList(),
            reason = reason,
            timeoutMillis = 1_000,
        )

    private fun failingSettings(error: Throwable): SettingsRepository =
        object : SettingsRepository by settings {
            override suspend fun setToolAlwaysAllowed(
                function: ToolRef,
                allowed: Boolean,
            ) {
                throw error
            }
        }

    @Test
    fun `it saves the grant and approves the waiting call`() =
        runTest {
            val answer = async { confirmations.await("c1", request()) }
            advanceUntilIdle()

            val saved = AllowToolAlwaysUseCase(confirmations, settings)("c1")

            assertTrue(saved)
            assertEquals(ConfirmationDecision.CONFIRMED, answer.await())
            assertEquals(setOf(ref), settings.toolPolicies.first().alwaysAllowed)
        }

    @Test
    fun `it does nothing for a confirmation that is not waiting`() =
        runTest {
            val saved = AllowToolAlwaysUseCase(confirmations, settings)("nope")

            assertFalse(saved)
            assertEquals(emptySet<ToolRef>(), settings.toolPolicies.first().alwaysAllowed)
        }

    @Test
    fun `a repeat of a call with an unknown outcome is never always allowed`() =
        runTest {
            val answer = async { confirmations.await("c1", request(ConfirmationReason.PREVIOUS_OUTCOME_UNKNOWN)) }
            advanceUntilIdle()

            val saved = AllowToolAlwaysUseCase(confirmations, settings)("c1")

            assertFalse(saved)
            assertEquals(emptySet<ToolRef>(), settings.toolPolicies.first().alwaysAllowed)
            assertTrue(answer.isActive)
            confirmations.resolve("c1", ConfirmationDecision.DENIED)
            answer.await()
        }

    @Test
    fun `when the grant can't be saved the call is still approved and no grant is claimed`() =
        runTest {
            val answer = async { confirmations.await("c1", request()) }
            advanceUntilIdle()

            val saved = AllowToolAlwaysUseCase(confirmations, failingSettings(IOException("disk full")))("c1")

            assertFalse(saved)
            assertEquals(ConfirmationDecision.CONFIRMED, answer.await())
            assertEquals(emptySet<ToolRef>(), settings.toolPolicies.first().alwaysAllowed)
        }

    @Test
    fun `cancellation while saving is rethrown and leaves the question open`() =
        runTest {
            val answer = async { confirmations.await("c1", request()) }
            advanceUntilIdle()

            try {
                AllowToolAlwaysUseCase(confirmations, failingSettings(CancellationException("stopped")))("c1")
                fail("expected the cancellation to propagate")
            } catch (expected: CancellationException) {
                assertEquals("stopped", expected.message)
            }

            assertTrue(answer.isActive)
            confirmations.resolve("c1", ConfirmationDecision.DENIED)
            answer.await()
        }
}
