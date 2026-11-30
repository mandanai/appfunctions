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

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.example.appfunctions.agent.domain.tools.ToolExposureMode
import com.example.appfunctions.agent.domain.tools.ToolExposureSettings
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.llm.gemini.live.GeminiLiveVoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** Implementation of [SettingsRepository] using Jetpack DataStore. */
class DataStoreSettingsRepository
    @Inject
    constructor(
        private val dataStore: DataStore<Preferences>,
    ) : SettingsRepository {
        private object PreferencesKeys {
            val SERVICE_TIER = stringPreferencesKey("service_tier")
            val GEMINI_LIVE_VOICE = stringPreferencesKey("gemini_live_voice")
            val PINNED_APPS = stringSetPreferencesKey("pinned_apps")
            val DISCONNECTED_APPS = stringSetPreferencesKey("disconnected_apps")
            val PROGRESSIVE_TOOL_DISCLOSURE = booleanPreferencesKey("progressive_tool_disclosure")
            val TOOL_EXPOSURE_MODE = stringPreferencesKey("tool_exposure_mode")
            val ALLOWED_PACKAGES = stringSetPreferencesKey("tool_exposure_allowed_packages")
            val HIDDEN_FUNCTIONS = stringSetPreferencesKey("tool_exposure_hidden_functions")
        }

        override val progressiveToolDisclosure: Flow<Boolean> =
            dataStore.data.map { preferences ->
                preferences[PreferencesKeys.PROGRESSIVE_TOOL_DISCLOSURE] ?: true
            }

        override suspend fun setProgressiveToolDisclosure(enabled: Boolean) {
            dataStore.edit { preferences ->
                preferences[PreferencesKeys.PROGRESSIVE_TOOL_DISCLOSURE] = enabled
            }
        }

        override val serviceTier: Flow<ServiceTier> =
            dataStore.data.map { preferences ->
                preferences[PreferencesKeys.SERVICE_TIER]?.let { storedValue ->
                    ServiceTier.entries.find { it.name.equals(storedValue, ignoreCase = true) }
                } ?: ServiceTier.PRIORITY
            }

        override val geminiLiveVoice: Flow<GeminiLiveVoice> =
            dataStore.data.map { preferences ->
                GeminiLiveVoice.fromStoredValue(preferences[PreferencesKeys.GEMINI_LIVE_VOICE])
            }

        override val pinnedApps: Flow<Set<String>> =
            dataStore.data.map { preferences -> preferences[PreferencesKeys.PINNED_APPS] ?: emptySet() }

        override val disconnectedApps: Flow<Set<String>> =
            dataStore.data.map { preferences ->
                preferences[PreferencesKeys.DISCONNECTED_APPS] ?: emptySet()
            }

        override suspend fun setServiceTier(tier: ServiceTier) {
            dataStore.edit { preferences -> preferences[PreferencesKeys.SERVICE_TIER] = tier.name }
        }

        override suspend fun setGeminiLiveVoice(voice: GeminiLiveVoice) {
            dataStore.edit { preferences ->
                preferences[PreferencesKeys.GEMINI_LIVE_VOICE] = voice.name
            }
        }

        override suspend fun setAppPinned(
            packageName: String,
            pinned: Boolean,
        ) {
            dataStore.edit { preferences ->
                val currentPinned = preferences[PreferencesKeys.PINNED_APPS] ?: emptySet()
                val newPinned =
                    if (pinned) {
                        currentPinned + packageName
                    } else {
                        currentPinned - packageName
                    }
                preferences[PreferencesKeys.PINNED_APPS] = newPinned
            }
        }

        override suspend fun setAppConnected(
            packageName: String,
            connected: Boolean,
        ) {
            dataStore.edit { preferences ->
                val currentDisconnected = preferences[PreferencesKeys.DISCONNECTED_APPS] ?: emptySet()
                val newDisconnected =
                    if (connected) {
                        currentDisconnected - packageName
                    } else {
                        currentDisconnected + packageName
                    }
                preferences[PreferencesKeys.DISCONNECTED_APPS] = newDisconnected
            }
        }

        override val toolExposure: Flow<ToolExposureSettings> =
            dataStore.data.map { preferences ->
                ToolExposureSettings(
                    mode =
                        ToolExposureMode.entries.find { it.name == preferences[PreferencesKeys.TOOL_EXPOSURE_MODE] }
                            ?: ToolExposureMode.ALL_DISCOVERED,
                    allowedPackages = preferences[PreferencesKeys.ALLOWED_PACKAGES] ?: emptySet(),
                    hiddenFunctions =
                        preferences[PreferencesKeys.HIDDEN_FUNCTIONS].orEmpty().mapNotNullTo(mutableSetOf(), ToolRef::fromKey),
                )
            }

        override suspend fun setToolExposureMode(mode: ToolExposureMode) {
            dataStore.edit { preferences -> preferences[PreferencesKeys.TOOL_EXPOSURE_MODE] = mode.name }
        }

        override suspend fun setPackageAllowed(
            packageName: String,
            allowed: Boolean,
        ) {
            dataStore.edit { preferences ->
                val current = preferences[PreferencesKeys.ALLOWED_PACKAGES] ?: emptySet()
                preferences[PreferencesKeys.ALLOWED_PACKAGES] = if (allowed) current + packageName else current - packageName
            }
        }

        override suspend fun setFunctionHidden(
            function: ToolRef,
            hidden: Boolean,
        ) {
            dataStore.edit { preferences ->
                val current = preferences[PreferencesKeys.HIDDEN_FUNCTIONS] ?: emptySet()
                preferences[PreferencesKeys.HIDDEN_FUNCTIONS] = if (hidden) current + function.key else current - function.key
            }
        }
    }
