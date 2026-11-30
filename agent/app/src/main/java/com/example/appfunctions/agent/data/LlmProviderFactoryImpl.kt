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

import com.example.appfunctions.agent.domain.LiveLlmProvider
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderConfigurationRepository
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.gemini.GeminiChatProvider
import com.example.appfunctions.agent.llm.openai.OpenAiCompatibleProvider
import com.example.appfunctions.agent.llm.openai.OpenAiToolConverter
import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** Implementation of [LlmProviderFactory]. */
@Singleton
class LlmProviderFactoryImpl
    @Inject
    constructor(
        private val configurations: ProviderConfigurationRepository,
        private val geminiEngine: GeminiProviderImpl,
        private val geminiLiveProvider: GeminiLiveProviderImpl,
        private val httpClient: HttpClient,
        private val openAiToolConverter: OpenAiToolConverter,
    ) : LlmProviderFactory {
        override suspend fun getProvider(name: LlmProviderName): LlmProvider? = configurations.configuration(name).first()?.let(::create)

        override fun create(configuration: ProviderConfiguration): LlmProvider =
            when (configuration) {
                is ProviderConfiguration.Gemini -> GeminiChatProvider(configuration.apiKey, geminiEngine)
                is ProviderConfiguration.OpenAiCompatible ->
                    OpenAiCompatibleProvider(configuration, httpClient, openAiToolConverter)
            }

        override fun getLiveProvider(name: LlmProviderName): LiveLlmProvider? =
            when (name) {
                LlmProviderName.GEMINI -> geminiLiveProvider
                LlmProviderName.OPENAI_COMPATIBLE -> null
            }
    }
