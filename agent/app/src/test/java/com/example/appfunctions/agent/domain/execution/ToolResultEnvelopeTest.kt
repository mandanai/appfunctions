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

import com.example.appfunctions.agent.llm.core.ToolOutcome
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ToolResultEnvelopeTest {
    @Test
    fun `an envelope names the status and the machine-readable reason`() {
        val json =
            Json.parseToJsonElement(
                ToolResultEnvelope.content(ToolOutcome.REJECTED, ToolFailureReason.INVALID_ARGUMENTS, "bad"),
            ).jsonObject

        assertEquals("rejected", json["status"]!!.jsonPrimitive.content)
        assertEquals("invalid_arguments", json["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
        assertEquals("bad", json["error"]!!.jsonObject["message"]!!.jsonPrimitive.content)
        assertFalse("retry" in json)
    }

    @Test
    fun `an uncertain outcome tells the model not to retry on its own`() {
        val json =
            Json.parseToJsonElement(
                ToolResultEnvelope.content(ToolOutcome.UNCERTAIN, ToolFailureReason.INTERRUPTED, "may have run"),
            ).jsonObject

        assertEquals("do_not_retry_without_user_confirmation", json["retry"]!!.jsonPrimitive.content)
    }

    @Test
    fun `an output carries the status and reason next to the content`() {
        val output = ToolResultEnvelope.notExecuted("f", "c1", ToolFailureReason.TURN_HANDED_TO_USER, "skipped", "pkg")

        assertEquals(ToolOutcome.NOT_EXECUTED, output.status)
        assertEquals(ToolFailureReason.TURN_HANDED_TO_USER, output.reason)
        assertEquals("pkg", output.packageName)
        assertEquals("c1", output.callId)
    }
}
