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

import com.example.appfunctions.agent.domain.ProviderResult
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderResolution
import com.example.appfunctions.agent.llm.configuration.ProviderResolver
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.gemini.GeminiChatProvider
import com.example.appfunctions.agent.llm.openai.OpenAiCompatibleProvider
import com.example.appfunctions.agent.llm.openai.OpenAiToolConverter
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmProviderFactoryImplTest {
    private val resolver = mockk<ProviderResolver>()
    private val factory =
        LlmProviderFactoryImpl(
            resolver = resolver,
            geminiEngine = mockk(relaxed = true),
            geminiLiveProvider = mockk(relaxed = true),
            httpClient = HttpClient(MockEngine { respondOk() }),
            openAiToolConverter = OpenAiToolConverter(GeminiToolConverter()),
        )

    private val gemini = ProviderProfile.defaultGemini()
    private val openAi =
        ProviderProfile(
            id = "local",
            displayName = "Local",
            providerType = LlmProviderName.OPENAI_COMPATIBLE,
            baseUrl = "http://localhost:11434/v1",
        )

    @Test
    fun getProvider_forAReadyProfile_buildsTheMatchingProvider() =
        runTest {
            val geminiConfiguration = ProviderConfiguration.Gemini(gemini, Secret("k"))
            val openAiConfiguration = ProviderConfiguration.OpenAiCompatible(openAi, "http://localhost:11434/v1", null)
            coEvery { resolver.resolve(gemini) } returns ProviderResolution.Ready(geminiConfiguration)
            coEvery { resolver.resolve(openAi) } returns ProviderResolution.Ready(openAiConfiguration)

            val geminiResult = factory.getProvider(gemini) as ProviderResult.Ready
            val openAiResult = factory.getProvider(openAi) as ProviderResult.Ready

            assertTrue(geminiResult.provider is GeminiChatProvider)
            assertEquals(geminiConfiguration, geminiResult.configuration)
            assertTrue(openAiResult.provider is OpenAiCompatibleProvider)
        }

    @Test
    fun getProvider_forAProfileThatCannotBeUsed_explainsWhy() =
        runTest {
            coEvery { resolver.resolve(gemini) } returns ProviderResolution.CredentialMissing("Gemini")

            val result = factory.getProvider(gemini)

            assertEquals(ProviderResult.Unavailable("Gemini has no stored credential. Add one in its settings."), result)
        }

    @Test
    fun getProvider_byName_usesTheFallbackProfile() =
        runTest {
            coEvery { resolver.profileFor(LlmProviderName.OPENAI_COMPATIBLE) } returns openAi
            coEvery { resolver.resolve(openAi) } returns
                ProviderResolution.Ready(ProviderConfiguration.OpenAiCompatible(openAi, "http://localhost:11434/v1", null))

            assertTrue(factory.getProvider(LlmProviderName.OPENAI_COMPATIBLE) is OpenAiCompatibleProvider)
        }

    @Test
    fun getProvider_byName_isNullWhenThereIsNoProfileOrItIsNotUsable() =
        runTest {
            coEvery { resolver.profileFor(LlmProviderName.OPENAI_COMPATIBLE) } returns null
            coEvery { resolver.profileFor(LlmProviderName.GEMINI) } returns gemini
            coEvery { resolver.resolve(gemini) } returns ProviderResolution.CredentialMissing("Gemini")

            assertNull(factory.getProvider(LlmProviderName.OPENAI_COMPATIBLE))
            assertNull(factory.getProvider(LlmProviderName.GEMINI))
        }

    @Test
    fun getLiveProvider_existsOnlyForGemini() {
        assertTrue(factory.getLiveProvider(LlmProviderName.GEMINI) != null)
        assertNull(factory.getLiveProvider(LlmProviderName.OPENAI_COMPATIBLE))
    }
}
