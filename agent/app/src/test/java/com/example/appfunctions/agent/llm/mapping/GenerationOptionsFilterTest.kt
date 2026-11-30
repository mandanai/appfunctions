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

import com.example.appfunctions.agent.data.ServiceTier
import com.example.appfunctions.agent.domain.tools.ToolNamingPolicy
import com.example.appfunctions.agent.llm.core.GenerationOptions
import com.example.appfunctions.agent.llm.core.GenerationParameter
import com.example.appfunctions.agent.llm.core.OutputLimit
import com.example.appfunctions.agent.llm.core.ProviderCapabilities
import com.example.appfunctions.agent.llm.core.ReasoningEffort
import com.example.appfunctions.agent.llm.core.SUPPORTED
import com.example.appfunctions.agent.llm.core.Support
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GenerationOptionsFilterTest {
    private val nothing =
        ProviderCapabilities(
            toolCalling = SUPPORTED,
            multipleToolCalls = SUPPORTED,
            parallelToolCalls = SUPPORTED,
            streaming = Support.Unsupported("no"),
            reasoningEffort = Support.Unsupported("not a reasoning model"),
            modelDiscovery = SUPPORTED,
            outputLimit = Support.Unsupported("no limit"),
            imagesInToolResults = Support.Unsupported("no"),
            toolNaming = ToolNamingPolicy.GEMINI,
            strictToolSchemas = Support.Unsupported("no"),
        )

    private val everything =
        nothing.copy(
            reasoningEffort = Support.Supported(setOf(ReasoningEffort.LOW, ReasoningEffort.HIGH)),
            outputLimit = Support.Supported(OutputLimit("max_tokens", maxValue = 1000)),
            generationParameters = GenerationParameter.entries.toSet(),
        )

    private val all =
        GenerationOptions(
            temperature = 0.3,
            topP = 0.8,
            maxOutputTokens = 5000,
            reasoningEffort = ReasoningEffort.HIGH,
            serviceTier = ServiceTier.PRIORITY,
            parallelToolCalls = true,
        )

    @Test
    fun `unset options are never reported as dropped`() {
        val restricted = GenerationOptions().restrictTo(nothing)

        assertEquals(GenerationOptions(), restricted.options)
        assertEquals(emptyList<Any>(), restricted.dropped)
    }

    @Test
    fun `a model that supports nothing drops every option that was set with its reason`() {
        val restricted = all.restrictTo(nothing)

        assertEquals(GenerationOptions(), restricted.options)
        assertEquals(
            GenerationParameter.entries.filter { it !in setOf(GenerationParameter.STREAM_USAGE) }.toSet(),
            restricted.dropped.map { it.parameter }.toSet(),
        )
        assertEquals("not a reasoning model", restricted.dropped.single { it.parameter == GenerationParameter.REASONING_EFFORT }.reason)
    }

    @Test
    fun `supported options pass through and the output limit is capped`() {
        val restricted = all.restrictTo(everything)

        assertEquals(0.3, restricted.options.temperature)
        assertEquals(ServiceTier.PRIORITY, restricted.options.serviceTier)
        assertEquals(true, restricted.options.parallelToolCalls)
        assertEquals(ReasoningEffort.HIGH, restricted.options.reasoningEffort)
        assertEquals(1000, restricted.options.maxOutputTokens)
        assertEquals(emptyList<Any>(), restricted.dropped)
    }

    @Test
    fun `an effort the model does not accept is dropped`() {
        val restricted = GenerationOptions(reasoningEffort = ReasoningEffort.MINIMAL).restrictTo(everything)

        assertNull(restricted.options.reasoningEffort)
        assertEquals(listOf(GenerationParameter.REASONING_EFFORT), restricted.dropped.map { it.parameter })
    }

    @Test
    fun `parallel tool calls are a request flag only when listed as a generation parameter`() {
        val informationalOnly = everything.copy(generationParameters = emptySet())

        assertNull(GenerationOptions(parallelToolCalls = true).restrictTo(informationalOnly).options.parallelToolCalls)
    }
}
