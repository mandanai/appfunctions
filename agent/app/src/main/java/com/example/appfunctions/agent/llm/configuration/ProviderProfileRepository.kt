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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Persistent, non-sensitive provider profiles and the choice of the active one. */
interface ProviderProfileRepository {
    /** All profiles, the built-in Gemini profile first; always contains it. */
    val profiles: Flow<List<ProviderProfile>>

    /** The profile new threads and Live start on; the built-in one when the stored choice is gone. */
    val activeProfile: Flow<ProviderProfile>

    suspend fun get(id: String): ProviderProfile?

    /** Adds the profile, or replaces the one with the same id. */
    suspend fun upsert(profile: ProviderProfile)

    /** Copies the settings of [id] into a new profile without its credential; null if [id] is unknown. */
    suspend fun duplicate(id: String): ProviderProfile?

    /** Removes the profile and its credential; false, changing nothing, for the built-in or an unknown id. */
    suspend fun delete(id: String): Boolean

    suspend fun setActive(id: String)

    /** Resets the built-in Gemini profile to its defaults, keeps its credential, and makes it active. */
    suspend fun restoreDefaultGemini()
}

/** The provider type new threads and Live start on. */
val ProviderProfileRepository.activeProviderType: Flow<LlmProviderName>
    get() = activeProfile.map { it.providerType }.distinctUntilChanged()
