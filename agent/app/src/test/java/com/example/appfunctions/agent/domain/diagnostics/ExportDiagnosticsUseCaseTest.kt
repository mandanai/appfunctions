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

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportDiagnosticsUseCaseTest {
    private class Clock : DiagnosticsClock() {
        override fun nowEpochMillis() = 42L
    }

    private val environment = DiagnosticsEnvironment("1.2.3", "debug", isDebugBuild = true, sdkInt = 36)

    private fun export(
        runs: List<DiagnosticRun>,
        id: String? = null,
    ): JsonObject {
        val text = runBlocking { ExportDiagnosticsUseCase(FakeDiagnosticsRepository(runs), Clock(), environment)(id) }
        return Json.parseToJsonElement(text).jsonObject
    }

    @Test
    fun `the export describes the build and every run with its provider, totals and events`() {
        val json = export(listOf(sampleRun("a"), sampleRun("b")))

        assertEquals(1, json["schemaVersion"]!!.jsonPrimitive.content.toInt())
        assertEquals("1.2.3", json["app"]!!.jsonObject["versionName"]!!.jsonPrimitive.content)
        val run = json["runs"]!!.jsonArray[0].jsonObject
        assertEquals("a", run["correlationId"]!!.jsonPrimitive.content)
        assertEquals("gpt-4o", run["provider"]!!.jsonObject["modelId"]!!.jsonPrimitive.content)
        assertEquals("https://gateway.example.com/v1", run["provider"]!!.jsonObject["endpoint"]!!.jsonPrimitive.content)
        assertEquals(15, run["tokens"]!!.jsonObject["total"]!!.jsonPrimitive.content.toInt())
        assertEquals(3, run["events"]!!.jsonArray.size)
        assertEquals(200, run["events"]!!.jsonArray[1].jsonObject["httpStatus"]!!.jsonPrimitive.content.toInt())
        assertEquals(2, json["runs"]!!.jsonArray.size)
    }

    @Test
    fun `a single run can be exported by its correlation id`() {
        val json = export(listOf(sampleRun("a"), sampleRun("b")), id = "b")

        assertEquals(listOf("b"), json["runs"]!!.jsonArray.map { it.jsonObject["correlationId"]!!.jsonPrimitive.content })
    }

    @Test
    fun `the export never carries thread or message identifiers`() {
        val text = export(listOf(sampleRun())).toString()

        assertFalse(text.contains("thread-secret-id"))
        assertFalse(text.contains("message-secret-id"))
    }

    @Test
    fun `a secret that reached a stored string is masked in the export`() {
        val leaky =
            sampleRun(
                events =
                    listOf(
                        TraceEvent(TraceEventType.TOOL_CALL_REJECTED, detail = "Authorization: Bearer abcdefghijklmnop", functionId = "f"),
                    ),
            )

        val text = export(listOf(leaky)).toString()

        assertFalse(text.contains("abcdefghijklmnop"))
        assertTrue(text.contains("functionId"))
    }

    @Test
    fun `an empty store exports an empty list of runs`() {
        assertEquals(0, export(emptyList())["runs"]!!.jsonArray.size)
    }
}
