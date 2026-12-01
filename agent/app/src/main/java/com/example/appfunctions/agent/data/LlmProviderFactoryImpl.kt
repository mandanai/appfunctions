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

import com.example.appfunctions.agent.di.OpenAiHttpClient
import com.example.appfunctions.agent.domain.LiveLlmProvider
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.domain.ProviderResult
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderResolution
import com.example.appfunctions.agent.llm.configuration.ProviderResolver
import com.example.appfunctions.agent.llm.configuration.failureMessage
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.gemini.GeminiChatProvider
import com.example.appfunctions.agent.llm.gemini.GeminiProviderImpl
import com.example.appfunctions.agent.llm.gemini.live.GeminiLiveProviderImpl
import com.example.appfunctions.agent.llm.openai.OpenAiCompatibleProvider
import com.example.appfunctions.agent.llm.openai.OpenAiToolRenderer
import com.example.appfunctions.agent.llm.security.RedactingLlmProvider
import com.example.appfunctions.agent.llm.security.Redactor
import io.ktor.client.HttpClient
import javax.inject.Inject
import javax.inject.Singleton

/** Implementation of [LlmProviderFactory]. */
@Singleton
class LlmProviderFactoryImpl
    @Inject
    constructor(
        private val resolver: ProviderResolver,
        private val geminiEngine: GeminiProviderImpl,
        private val geminiLiveProvider: GeminiLiveProviderImpl,
        @OpenAiHttpClient private val httpClient: HttpClient,
        private val openAiToolRenderer: OpenAiToolRenderer,
    ) : LlmProviderFactory {
        override suspend fun getProvider(profile: ProviderProfile): ProviderResult =
            when (val resolution = resolver.resolve(profile)) {
                is ProviderResolution.Ready -> ProviderResult.Ready(create(resolution.configuration), resolution.configuration)
                else -> ProviderResult.Unavailable(checkNotNull(resolution.failureMessage))
            }

        override fun create(configuration: ProviderConfiguration): LlmProvider {
            val provider =
                when (configuration) {
                    is ProviderConfiguration.Gemini -> GeminiChatProvider(configuration, geminiEngine)
                    is ProviderConfiguration.OpenAiCompatible ->
                        OpenAiCompatibleProvider(configuration, httpClient, openAiToolRenderer)
                }
            return RedactingLlmProvider(provider, Redactor.forConfiguration(configuration))
        }

        override fun getLiveProvider(name: LlmProviderName): LiveLlmProvider? =
            when (name) {
                LlmProviderName.GEMINI -> geminiLiveProvider
                LlmProviderName.OPENAI_COMPATIBLE -> null
            }
    }
