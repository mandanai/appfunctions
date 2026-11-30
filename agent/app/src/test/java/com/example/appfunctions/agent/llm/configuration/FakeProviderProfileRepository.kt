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

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class FakeProviderProfileRepository(
    initial: List<ProviderProfile> = emptyList(),
    activeId: String = ProviderProfile.DEFAULT_GEMINI_ID,
) : ProviderProfileRepository {
    private val stored = MutableStateFlow(initial)
    private val active = MutableStateFlow(activeId)

    override val profiles: Flow<List<ProviderProfile>> = stored.map(::withBuiltIn)

    override val activeProfile: Flow<ProviderProfile> =
        combine(profiles, active) { all, id -> all.find { it.id == id } ?: all.first() }

    override suspend fun get(id: String): ProviderProfile? = profiles.first().find { it.id == id }

    override suspend fun upsert(profile: ProviderProfile) {
        val all = stored.value
        stored.value = if (all.any { it.id == profile.id }) all.map { if (it.id == profile.id) profile else it } else all + profile
    }

    override suspend fun duplicate(id: String): ProviderProfile? {
        val source = get(id) ?: return null
        val copy = source.copy(id = "copy-of-$id", displayName = "${source.displayName} (copy)", credentialRef = null)
        upsert(copy)
        return copy
    }

    override suspend fun delete(id: String): Boolean {
        val target = get(id)?.takeUnless { it.isBuiltIn } ?: return false
        stored.value -= target
        return true
    }

    override suspend fun setActive(id: String) {
        active.value = id
    }

    override suspend fun restoreDefaultGemini() {
        upsert(ProviderProfile.defaultGemini())
        active.value = ProviderProfile.DEFAULT_GEMINI_ID
    }

    private fun withBuiltIn(list: List<ProviderProfile>): List<ProviderProfile> =
        listOf(list.find { it.isBuiltIn } ?: ProviderProfile.defaultGemini()) + list.filterNot { it.isBuiltIn }
}
