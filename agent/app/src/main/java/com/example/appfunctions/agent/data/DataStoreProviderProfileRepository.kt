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

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.CredentialRepository
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderProfileJson
import com.example.appfunctions.agent.llm.configuration.ProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.secretHeaderRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "ProviderProfiles"

internal object ProviderProfileKeys {
    val PROFILES = stringPreferencesKey("provider_profiles_v1")
    val ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")
}

/** [ProviderProfileRepository] on the settings DataStore, with secrets delegated to [CredentialRepository]. */
@Singleton
class DataStoreProviderProfileRepository
    @Inject
    constructor(
        private val dataStore: DataStore<Preferences>,
        private val credentials: CredentialRepository,
        private val legacyMigration: LegacyProviderSettingsMigration,
    ) : ProviderProfileRepository {
        override val profiles: Flow<List<ProviderProfile>> =
            flow {
                legacyMigration.migrateIfNeeded()
                emitAll(dataStore.data.map { it.profileList() }.distinctUntilChanged())
            }

        override val activeProfile: Flow<ProviderProfile> =
            flow {
                legacyMigration.migrateIfNeeded()
                emitAll(
                    dataStore.data
                        .map { preferences ->
                            val all = preferences.profileList()
                            all.find { it.id == preferences[ProviderProfileKeys.ACTIVE_PROFILE_ID] } ?: all.first()
                        }
                        .distinctUntilChanged(),
                )
            }

        override suspend fun get(id: String): ProviderProfile? = profiles.first().find { it.id == id }

        override suspend fun upsert(profile: ProviderProfile) {
            legacyMigration.migrateIfNeeded()
            dataStore.edit { preferences ->
                val all = preferences.profileList()
                val updated = if (all.any { it.id == profile.id }) all.map { if (it.id == profile.id) profile else it } else all + profile
                preferences.writeProfiles(updated)
            }
        }

        override suspend fun duplicate(id: String): ProviderProfile? {
            legacyMigration.migrateIfNeeded()
            var copy: ProviderProfile? = null
            dataStore.edit { preferences ->
                val all = preferences.profileList()
                val source = all.find { it.id == id } ?: return@edit
                val names = all.map { it.displayName.lowercase() }.toSet()
                val newName =
                    generateSequence(1) { it + 1 }
                        .map { n -> if (n == 1) "${source.displayName} (copy)" else "${source.displayName} (copy $n)" }
                        .first { it.lowercase() !in names }
                copy = source.copy(id = UUID.randomUUID().toString(), displayName = newName, credentialRef = null)
                preferences.writeProfiles(all + requireNotNull(copy))
            }
            return copy
        }

        override suspend fun delete(id: String): Boolean {
            legacyMigration.migrateIfNeeded()
            var deleted = false
            var headerRefs = emptyList<CredentialRef>()
            dataStore.edit { preferences ->
                val all = preferences.profileList()
                val target = all.find { it.id == id }
                if (target == null || target.isBuiltIn) return@edit
                preferences.writeProfiles(all - target)
                if (preferences[ProviderProfileKeys.ACTIVE_PROFILE_ID] == id) {
                    preferences[ProviderProfileKeys.ACTIVE_PROFILE_ID] = ProviderProfile.DEFAULT_GEMINI_ID
                }
                headerRefs = target.secretHeaderNames.map(target::secretHeaderRef)
                deleted = true
            }
            if (deleted) {
                credentials.delete(CredentialRef(id))
                headerRefs.forEach { credentials.delete(it) }
            }
            return deleted
        }

        override suspend fun setActive(id: String) {
            legacyMigration.migrateIfNeeded()
            dataStore.edit { preferences ->
                if (preferences.profileList().any { it.id == id }) preferences[ProviderProfileKeys.ACTIVE_PROFILE_ID] = id
            }
        }

        override suspend fun restoreDefaultGemini() {
            legacyMigration.migrateIfNeeded()
            dataStore.edit { preferences ->
                val defaults = ProviderProfile.defaultGemini()
                preferences.writeProfiles(preferences.profileList().map { if (it.isBuiltIn) defaults else it })
                preferences[ProviderProfileKeys.ACTIVE_PROFILE_ID] = defaults.id
            }
        }

        /** The stored profiles with the built-in one guaranteed and first; a corrupt blob reads as empty. */
        private fun Preferences.profileList(): List<ProviderProfile> {
            val stored =
                this[ProviderProfileKeys.PROFILES]?.let { json ->
                    try {
                        ProviderProfileJson.decodeFromString<List<ProviderProfile>>(json)
                    } catch (e: SerializationException) {
                        Log.w(TAG, "Stored provider profiles are unreadable and read as empty: ${e.javaClass.simpleName}")
                        emptyList()
                    } catch (e: IllegalArgumentException) {
                        Log.w(TAG, "Stored provider profiles are unreadable and read as empty: ${e.javaClass.simpleName}")
                        emptyList()
                    }
                }.orEmpty()
            val builtIn = stored.find { it.isBuiltIn } ?: ProviderProfile.defaultGemini()
            return listOf(builtIn) + stored.filterNot { it.isBuiltIn }
        }

        private fun MutablePreferences.writeProfiles(profiles: List<ProviderProfile>) {
            this[ProviderProfileKeys.PROFILES] = ProviderProfileJson.encodeToString(profiles)
        }
    }
