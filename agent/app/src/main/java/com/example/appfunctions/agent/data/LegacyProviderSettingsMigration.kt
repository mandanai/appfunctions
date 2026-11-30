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
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.CredentialRepository
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderProfileJson
import com.example.appfunctions.agent.llm.configuration.ProviderProfileUpgrade
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.configuration.effectiveCredentialRef
import com.example.appfunctions.agent.security.TransportPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Moves the single Gemini key and OpenAI-compatible settings that earlier versions kept as
 * plaintext preferences into profiles and the credential store. Safe to run repeatedly: each secret
 * is stored and read back before the one settings edit that writes the profiles and removes the
 * plaintext keys. If a secret can't be stored and read back, for instance because the Keystore is
 * unusable, nothing is changed and the migration is retried on the next access, so no key is lost.
 */
@Singleton
class LegacyProviderSettingsMigration
    @Inject
    constructor(
        private val dataStore: DataStore<Preferences>,
        private val credentials: CredentialRepository,
        private val transportPolicy: TransportPolicy = TransportPolicy(),
    ) {
        private val mutex = Mutex()

        @Volatile private var done = false

        suspend fun migrateIfNeeded() {
            if (done) return
            mutex.withLock {
                if (done) return
                val preferences = dataStore.data.first()
                val moved = preferences[ProviderProfileKeys.PROFILES] != null || migrate(preferences)
                if (moved) upgradeProfiles()
                done = moved
            }
        }

        /**
         * One-time rewrites of stored profiles for rules added after they were saved: keyless profiles
         * become explicit "no authentication", and loopback http profiles opt in to cleartext where this
         * build allows it. The cleartext step is retried until a build that allows it has run.
         */
        private suspend fun upgradeProfiles() {
            val preferences = dataStore.data.first()
            val authDone = preferences[AUTH_UPGRADED] == true
            val cleartextDone = preferences[CLEARTEXT_UPGRADED] == true
            val runCleartext = !cleartextDone && transportPolicy.cleartextAvailable
            if (authDone && !runCleartext) return
            val json = preferences[ProviderProfileKeys.PROFILES] ?: return
            val stored =
                try {
                    ProviderProfileJson.decodeFromString<List<ProviderProfile>>(json)
                } catch (e: SerializationException) {
                    return
                } catch (e: IllegalArgumentException) {
                    return
                }
            val upgraded =
                stored.map { profile ->
                    var result = profile
                    if (!authDone) {
                        val hasCredential =
                            try {
                                credentials.get(profile.effectiveCredentialRef) != null
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                false
                            }
                        result = ProviderProfileUpgrade.withExplicitNoAuth(result, hasCredential)
                    }
                    if (runCleartext) result = ProviderProfileUpgrade.withCleartextOptIn(result, transportPolicy)
                    result
                }
            dataStore.edit { edited ->
                if (upgraded != stored) edited[ProviderProfileKeys.PROFILES] = ProviderProfileJson.encodeToString(upgraded)
                edited[AUTH_UPGRADED] = true
                if (runCleartext) edited[CLEARTEXT_UPGRADED] = true
            }
        }

        /** Returns whether the legacy settings are now fully moved. */
        private suspend fun migrate(preferences: Preferences): Boolean {
            val geminiKey = preferences[GEMINI_API_KEY].orBlankNull()
            val openAiKey = preferences[OPENAI_API_KEY].orBlankNull()
            val openAiBaseUrl = preferences[OPENAI_BASE_URL].orBlankNull()
            val openAiModel = preferences[OPENAI_DEFAULT_MODEL].orBlankNull()
            val hasOpenAi = openAiKey != null || openAiBaseUrl != null || openAiModel != null

            val gemini = ProviderProfile.defaultGemini()
            if (geminiKey != null && !storeAndVerify(requireNotNull(gemini.credentialRef), geminiKey)) return false

            val openAi =
                if (hasOpenAi) {
                    val id = ProviderProfile.DEFAULT_OPENAI_COMPATIBLE_ID
                    if (openAiKey != null && !storeAndVerify(CredentialRef(id), openAiKey)) return false
                    ProviderProfile(
                        id = id,
                        displayName = LlmProviderName.OPENAI_COMPATIBLE.displayName,
                        providerType = LlmProviderName.OPENAI_COMPATIBLE,
                        baseUrl = openAiBaseUrl ?: ProviderProfile.OPENAI_BASE_URL,
                        modelId = openAiModel,
                        credentialRef = openAiKey?.let { CredentialRef(id) },
                    )
                } else {
                    null
                }

            val selected = preferences[SELECTED_PROVIDER]?.let { stored -> LlmProviderName.entries.find { it.name.equals(stored, true) } }
            val activeId = if (selected == LlmProviderName.OPENAI_COMPATIBLE && openAi != null) openAi.id else gemini.id

            dataStore.edit { edited ->
                if (edited[ProviderProfileKeys.PROFILES] != null) return@edit
                edited[ProviderProfileKeys.PROFILES] = ProviderProfileJson.encodeToString(listOfNotNull(gemini, openAi))
                edited[ProviderProfileKeys.ACTIVE_PROFILE_ID] = activeId
                edited.remove(GEMINI_API_KEY)
                edited.remove(OPENAI_API_KEY)
                edited.remove(OPENAI_BASE_URL)
                edited.remove(OPENAI_DEFAULT_MODEL)
                edited.remove(SELECTED_PROVIDER)
            }
            return true
        }

        private suspend fun storeAndVerify(
            ref: CredentialRef,
            value: String,
        ): Boolean =
            try {
                credentials.put(ref, Secret(value))
                (
                    credentials.get(
                        ref,
                    )?.reveal() == value
                ).also { if (!it) Log.w(TAG, "Credential '${ref.id}' did not read back after storing") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not store credential '${ref.id}': ${e.javaClass.simpleName}")
                false
            }

        private fun String?.orBlankNull(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

        private companion object {
            const val TAG = "ProviderMigration"
            val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
            val OPENAI_API_KEY = stringPreferencesKey("openai_api_key")
            val OPENAI_BASE_URL = stringPreferencesKey("openai_base_url")
            val OPENAI_DEFAULT_MODEL = stringPreferencesKey("openai_default_model")
            val SELECTED_PROVIDER = stringPreferencesKey("selected_provider")
            val AUTH_UPGRADED = booleanPreferencesKey("provider_profiles_auth_upgraded")
            val CLEARTEXT_UPGRADED = booleanPreferencesKey("provider_profiles_cleartext_upgraded")
        }
    }
