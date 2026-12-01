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
package com.example.appfunctions.agent.llm.registry

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.gemini.GeminiChatProvider
import com.example.appfunctions.agent.llm.gemini.GeminiProviderBuilder
import com.example.appfunctions.agent.llm.openai.OpenAiCompatibleProviderBuilder
import com.example.appfunctions.agent.llm.openai.OpenAiToolRenderer
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import io.mockk.mockk
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderRegistryTest {
    private val gemini = GeminiProviderBuilder(mockk(relaxed = true), mockk(relaxed = true))
    private val openAi = OpenAiCompatibleProviderBuilder(HttpClient(MockEngine { respondOk() }), OpenAiToolRenderer())
    private val registry =
        ProviderRegistry(mapOf(LlmProviderName.GEMINI to gemini, LlmProviderName.OPENAI_COMPATIBLE to openAi))

    @Test
    fun builderFor_routesEachProviderTypeToItsBuilder() {
        assertSame(gemini, registry.builderFor(LlmProviderName.GEMINI))
        assertSame(openAi, registry.builderFor(LlmProviderName.OPENAI_COMPATIBLE))
    }

    @Test
    fun init_withAMissingProviderType_fails() {
        val error = assertThrows(IllegalStateException::class.java) { ProviderRegistry(mapOf(LlmProviderName.GEMINI to gemini)) }

        assertTrue(error.message!!.contains("OPENAI_COMPATIBLE"))
    }

    @Test
    fun create_withTheWrongConfigurationType_isRejected() {
        val configuration = ProviderConfiguration.Gemini(ProviderProfile.defaultGemini(), Secret("k"))

        assertThrows(IllegalArgumentException::class.java) { openAi.create(configuration) }
    }

    @Test
    fun geminiBuilder_buildsAChatProviderAndExposesLive() {
        val configuration = ProviderConfiguration.Gemini(ProviderProfile.defaultGemini(), Secret("k"))

        assertTrue(gemini.create(configuration) is GeminiChatProvider)
        assertNotNull(gemini.liveProvider)
        assertNull(openAi.liveProvider)
    }
}
