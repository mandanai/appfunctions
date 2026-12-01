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
package com.example.appfunctions.agent.domain.diagnostics

import com.example.appfunctions.agent.domain.execution.TurnClock
import com.example.appfunctions.agent.domain.tools.ToolSet
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.LlmRequest
import com.example.appfunctions.agent.llm.core.LlmResponse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PayloadInspectionStoreTest {
    private val scope = TestScope()

    private fun store(debug: Boolean = true) =
        PayloadInspectionStore(DiagnosticsEnvironment("1", if (debug) "debug" else "release", debug, 36), TurnClock(), scope)

    private fun request(text: String = "hi") = LlmRequest("m", "system", listOf(ConversationItem.UserMessage(text)), ToolSet.NONE)

    private fun reply(text: String = "hello") = LlmResponse.Success(ConversationItem.AssistantTurn(listOf(AssistantPart.Text(text))))

    @Test
    fun `it is inactive until someone turns it on and captures nothing`() {
        val store = store()

        store.capture("r", 1, request(), reply())

        assertEquals(PayloadInspectionState.Inactive, store.state.value)
        assertTrue(store.payloads.value.isEmpty())
    }

    @Test
    fun `it does not exist in a release build`() {
        val store = store(debug = false)

        assertFalse(store.activate())
        store.capture("r", 1, request(), reply())

        assertEquals(PayloadInspectionState.Unavailable, store.state.value)
        assertTrue(store.payloads.value.isEmpty())
    }

    @Test
    fun `while on it keeps the request and reply with secrets masked`() {
        val store = store()
        store.activate()

        store.capture("r", 1, request("my key is Authorization: Bearer abcdefghijklmnop"), reply())

        val payload = store.payloads.value.single()
        assertEquals("r", payload.correlationId)
        assertTrue(payload.request.contains("my key is"))
        assertFalse(payload.request.contains("abcdefghijklmnop"))
        assertTrue(payload.response.contains("hello"))
    }

    @Test
    fun `a failed reply is kept as its error`() {
        val store = store()
        store.activate()

        store.capture("r", 1, request(), LlmResponse.Failure(LlmError.RateLimited("slow down")))

        assertTrue(store.payloads.value.single().response.contains("slow down"))
    }

    @Test
    fun `it keeps only the latest payloads and cuts long ones`() {
        val store = store()
        store.activate()

        repeat(PayloadInspectionStore.MAX_PAYLOADS + 5) {
            store.capture("r", it, request("x".repeat(PayloadInspectionStore.MAX_PAYLOAD_CHARS * 2)), reply())
        }

        val kept = store.payloads.value
        assertEquals(PayloadInspectionStore.MAX_PAYLOADS, kept.size)
        assertEquals(5, kept.first().iteration)
        assertTrue(kept.all { it.request.length <= PayloadInspectionStore.MAX_PAYLOAD_CHARS })
    }

    @Test
    fun `it turns itself off after its time and forgets what it held`() {
        val store = store()
        store.activate()
        store.capture("r", 1, request(), reply())

        scope.advanceTimeBy(PayloadInspectionStore.ACTIVE_MILLIS - 1)
        scope.runCurrent()
        assertTrue(store.state.value is PayloadInspectionState.Active)
        scope.advanceTimeBy(2)
        scope.runCurrent()

        assertEquals(PayloadInspectionState.Inactive, store.state.value)
        assertTrue(store.payloads.value.isEmpty())
    }

    @Test
    fun `turning it off clears what was captured`() {
        val store = store()
        store.activate()
        store.capture("r", 1, request(), reply())

        store.deactivate()

        assertEquals(PayloadInspectionState.Inactive, store.state.value)
        assertTrue(store.payloads.value.isEmpty())
    }
}
