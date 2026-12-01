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
package com.example.appfunctions.agent.llm.openai

import com.example.appfunctions.agent.di.OpenAiHttpClient
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.registry.ProviderBuilder
import io.ktor.client.HttpClient
import javax.inject.Inject

class OpenAiCompatibleProviderBuilder
    @Inject
    constructor(
        @OpenAiHttpClient private val httpClient: HttpClient,
        private val toolRenderer: OpenAiToolRenderer,
    ) : ProviderBuilder {
        override fun create(configuration: ProviderConfiguration): LlmProvider {
            require(configuration is ProviderConfiguration.OpenAiCompatible) { "Not an OpenAI-compatible configuration" }
            return OpenAiCompatibleProvider(configuration, httpClient, toolRenderer)
        }
    }
