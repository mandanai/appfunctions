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
package com.example.appfunctions.agent.llm.security

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.llm.core.ConnectionTestResult
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.core.LlmRequest
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.core.LlmStreamEvent
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.llm.core.TransportInfo
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class RedactingLlmProviderTest {
    private val delegate = mockk<LlmProvider>(relaxed = true)
    private val request = mockk<LlmRequest>(relaxed = true)
    private val provider =
        RedactingLlmProvider(delegate, Redactor(literalSecrets = listOf("gw-secret-value")))

    init {
        every { delegate.providerType } returns LlmProviderName.OPENAI_COMPATIBLE
    }

    @Test
    fun chat_masksASecretTheServerEchoedInTheError() =
        runTest {
            coEvery { delegate.chat(request) } returns
                LlmResponse.Failure(LlmError.Authentication("bad key gw-secret-value"))

            val error = (provider.chat(request) as LlmResponse.Failure).error

            assertEquals(LlmError.Authentication("bad key ***"), error)
        }

    @Test
    fun chat_keepsTheTransportInfoWhenMaskingAFailure() =
        runTest {
            val transport = TransportInfo(httpStatus = 401, attempts = 1)
            coEvery { delegate.chat(request) } returns
                LlmResponse.Failure(LlmError.Authentication("bad key gw-secret-value"), transport)

            assertEquals(transport, (provider.chat(request) as LlmResponse.Failure).transport)
        }

    @Test
    fun stream_keepsTheTransportInfoWhenMaskingAFailure() =
        runTest {
            val transport = TransportInfo(httpStatus = 502, attempts = 3)
            every { delegate.stream(request) } returns
                flowOf(LlmStreamEvent.Failed(LlmError.Server(502, "gw-secret-value"), transport))

            assertEquals(transport, (provider.stream(request).toList().single() as LlmStreamEvent.Failed).transport)
        }

    @Test
    fun chat_passesASuccessThroughUntouched() =
        runTest {
            val success = mockk<LlmResponse.Success>()
            coEvery { delegate.chat(request) } returns success

            assertSame(success, provider.chat(request))
        }

    @Test
    fun stream_masksFailedEventsOnly() =
        runTest {
            val failed = LlmStreamEvent.Failed(LlmError.Server(502, "upstream said gw-secret-value"))
            val delta = LlmStreamEvent.TextDelta("gw-secret-value is just text here")
            every { delegate.stream(request) } returns flowOf(delta, failed)

            val events = provider.stream(request).toList()

            assertEquals(delta, events[0])
            assertEquals(LlmStreamEvent.Failed(LlmError.Server(502, "upstream said ***")), events[1])
        }

    @Test
    fun testConnectionAndListModels_maskTheirFailures() =
        runTest {
            coEvery { delegate.testConnection() } returns
                ConnectionTestResult.Failure(LlmError.InvalidRequest("Authorization: Bearer abcdefghij"))
            coEvery { delegate.listModels() } returns
                ModelDiscoveryResult.Failure(LlmError.Network("gw-secret-value timed out"))

            val test = (provider.testConnection() as ConnectionTestResult.Failure).error
            val models = (provider.listModels() as ModelDiscoveryResult.Failure).error

            assertFalse(test.message.contains("abcdefghij"))
            assertEquals("*** timed out", models.message)
        }

    @Test
    fun networkErrorToString_neverPrintsTheCause() {
        val error = LlmError.Network("down", IOException("https://h/ws?key=AIzaSy123456789"))

        assertFalse(error.toString().contains("AIzaSy"))
        assertTrue(error.toString().contains("down"))
    }
}
