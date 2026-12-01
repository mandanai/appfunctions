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
import com.example.appfunctions.agent.domain.LiveLlmProvider
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.core.LlmProvider
import dagger.MapKey

@MapKey
annotation class LlmProviderKey(val value: LlmProviderName)

/** Builds the [LlmProvider] for one provider type; it keeps no configuration or credential between calls. */
interface ProviderBuilder {
    /** Throws [IllegalArgumentException] if [configuration] is not this builder's provider type. */
    fun create(configuration: ProviderConfiguration): LlmProvider

    val liveProvider: LiveLlmProvider? get() = null
}
