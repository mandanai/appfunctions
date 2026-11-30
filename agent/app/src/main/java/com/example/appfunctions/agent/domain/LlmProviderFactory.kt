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
package com.example.appfunctions.agent.domain

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.core.LlmProvider

/** The outcome of building a provider from a stored profile. */
sealed interface ProviderResult {
    data class Ready(val provider: LlmProvider, val configuration: ProviderConfiguration) : ProviderResult

    /** The profile can't be used right now; [message] says why, for the user. */
    data class Unavailable(val message: String) : ProviderResult
}

/** Factory interface to get the correct [LlmProvider] or [LiveLlmProvider]. */
interface LlmProviderFactory {
    /** Builds the provider for [profile] from its current stored settings and credential. */
    suspend fun getProvider(profile: ProviderProfile): ProviderResult

    /** Returns the [LlmProvider] for the profile [name] falls back to, or null while it isn't usable. */
    suspend fun getProvider(name: LlmProviderName): LlmProvider?

    /** Returns an [LlmProvider] for [configuration], such as one the user has not saved yet. */
    fun create(configuration: ProviderConfiguration): LlmProvider

    /** Returns the [LiveLlmProvider] for [name], or null if that provider has no live voice. */
    fun getLiveProvider(name: LlmProviderName): LiveLlmProvider?
}

/** The live provider of [preferred], or else the first provider that has one. */
fun LlmProviderFactory.liveProviderFor(preferred: LlmProviderName): LiveLlmProvider? =
    getLiveProvider(preferred) ?: LlmProviderName.entries.firstNotNullOfOrNull { getLiveProvider(it) }
