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
package com.example.appfunctions.agent.llm.configuration

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.ServiceTier
import com.example.appfunctions.agent.ui.screens.agentdemo.FakeSettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ProviderConfigurationRepositoryTest {
    private val settings = FakeSettingsRepository()
    private val repository = SettingsProviderConfigurationRepository(settings)

    @Test
    fun `gemini is configured by a non blank key`() =
        runTest {
            assertEquals(null, repository.configuration(LlmProviderName.GEMINI).first())

            settings.setGeminiApiKey("  ")
            assertEquals(null, repository.configuration(LlmProviderName.GEMINI).first())

            settings.setGeminiApiKey("key")
            assertEquals(ProviderConfiguration.Gemini("key"), repository.configuration(LlmProviderName.GEMINI).first())
        }

    @Test
    fun `OpenAI needs a key but a local server does not`() =
        runTest {
            val type = LlmProviderName.OPENAI_COMPATIBLE
            assertEquals(null, repository.configuration(type).first())

            settings.setOpenAiSettings(OpenAiSettings(apiKey = "sk-1"))
            assertEquals(
                ProviderConfiguration.OpenAiCompatible("https://api.openai.com/v1", "sk-1", null),
                repository.configuration(type).first(),
            )

            settings.setOpenAiSettings(OpenAiSettings(baseUrl = "http://localhost:11434/v1/", defaultModel = " "))
            assertEquals(
                ProviderConfiguration.OpenAiCompatible("http://localhost:11434/v1", null, null),
                repository.configuration(type).first(),
            )
        }

    @Test
    fun `an invalid base URL leaves the provider unconfigured`() =
        runTest {
            settings.setOpenAiSettings(OpenAiSettings(baseUrl = "http://example.com/v1", apiKey = "sk"))

            assertEquals(null, repository.configuration(LlmProviderName.OPENAI_COMPATIBLE).first())
        }

    @Test
    fun `allConfigurations lists only configured providers`() =
        runTest {
            settings.setGeminiApiKey("key")

            assertEquals(setOf(LlmProviderName.GEMINI), repository.allConfigurations().first().keys)
        }

    @Test
    fun `allConfigurations does not emit again for unrelated setting changes`() =
        runTest {
            settings.setGeminiApiKey("key")
            val emissions = mutableListOf<Map<LlmProviderName, ProviderConfiguration>>()
            val job = launch(UnconfinedTestDispatcher(testScheduler)) { repository.allConfigurations().toList(emissions) }

            settings.setServiceTier(ServiceTier.PRIORITY)
            settings.setProgressiveToolDisclosure(false)
            settings.setAppPinned("com.example", true)
            assertEquals(1, emissions.size)

            settings.setGeminiApiKey("other")
            assertEquals(2, emissions.size)
            job.cancel()
        }
}
