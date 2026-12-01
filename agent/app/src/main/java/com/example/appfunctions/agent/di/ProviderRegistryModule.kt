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
package com.example.appfunctions.agent.di

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.llm.gemini.GeminiProviderBuilder
import com.example.appfunctions.agent.llm.openai.OpenAiCompatibleProviderBuilder
import com.example.appfunctions.agent.llm.registry.LlmProviderKey
import com.example.appfunctions.agent.llm.registry.ProviderBuilder
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap

@Module
@InstallIn(SingletonComponent::class)
abstract class ProviderRegistryModule {
    @Binds
    @IntoMap
    @LlmProviderKey(LlmProviderName.GEMINI)
    abstract fun bindGeminiBuilder(impl: GeminiProviderBuilder): ProviderBuilder

    @Binds
    @IntoMap
    @LlmProviderKey(LlmProviderName.OPENAI_COMPATIBLE)
    abstract fun bindOpenAiBuilder(impl: OpenAiCompatibleProviderBuilder): ProviderBuilder
}
