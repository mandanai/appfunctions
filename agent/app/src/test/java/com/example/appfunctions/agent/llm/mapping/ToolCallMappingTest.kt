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
package com.example.appfunctions.agent.llm.mapping

import com.example.appfunctions.agent.domain.LlmResponsePart
import com.example.appfunctions.agent.llm.core.AssistantPart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolCallMappingTest {
    private fun call(
        arguments: String,
        functionId: String? = "fn",
        packageName: String? = "pkg",
    ) = AssistantPart.ToolCall("c1", "wire", arguments, packageName, functionId)

    @Test
    fun `a resolved call becomes a tool call with parsed arguments`() {
        val part = call("""{"title":"x","count":2,"tags":["a"],"nested":{"k":true}}""").toLlmResponsePart() as LlmResponsePart.ToolCall

        assertEquals("pkg", part.packageName)
        assertEquals("fn", part.functionId)
        assertEquals(mapOf("title" to "x", "count" to 2L, "tags" to listOf("a"), "nested" to mapOf("k" to true)), part.arguments)
    }

    @Test
    fun `blank arguments mean a call without arguments`() {
        assertEquals(emptyMap<String, Any?>(), (call("").toLlmResponsePart() as LlmResponsePart.ToolCall).arguments)
    }

    @Test
    fun `an unresolved call becomes an unknown tool call under the name the model used`() {
        assertEquals(LlmResponsePart.UnknownToolCall("wire", "c1"), call("{}", functionId = null).toLlmResponsePart())
    }

    @Test
    fun `arguments that are not a JSON object are reported instead of dropped`() {
        listOf("not json", "[1,2]", "\"text\"", "{\"a\":").forEach { arguments ->
            val part = call(arguments).toLlmResponsePart()

            assertTrue("$arguments -> $part", part is LlmResponsePart.InvalidToolCallArguments)
        }
    }
}
