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
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsSettings
import com.example.appfunctions.agent.domain.execution.AgentLoopLimits
import com.example.appfunctions.agent.domain.policy.AppFunctionDataPolicy
import com.example.appfunctions.agent.domain.tools.ConfirmationRules
import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.domain.tools.ToolExposureMode
import com.example.appfunctions.agent.domain.tools.ToolExposureSettings
import com.example.appfunctions.agent.domain.tools.ToolPolicy
import com.example.appfunctions.agent.domain.tools.ToolPolicySettings
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.llm.gemini.live.GeminiLiveVoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject

/** Implementation of [SettingsRepository] using Jetpack DataStore. */
class DataStoreSettingsRepository
    @Inject
    constructor(
        private val dataStore: DataStore<Preferences>,
        private val bundledDataPolicy: BundledDataPolicySource = BundledDataPolicySource.NONE,
    ) : SettingsRepository {
        private object PreferencesKeys {
            val SERVICE_TIER = stringPreferencesKey("service_tier")
            val GEMINI_LIVE_VOICE = stringPreferencesKey("gemini_live_voice")
            val PINNED_APPS = stringSetPreferencesKey("pinned_apps")
            val DISCONNECTED_APPS = stringSetPreferencesKey("disconnected_apps")
            val PROGRESSIVE_TOOL_DISCLOSURE = booleanPreferencesKey("progressive_tool_disclosure")
            val GEMINI_IMAGE_PROMPTS_ALLOWED = booleanPreferencesKey("gemini_image_prompts_allowed")
            val TOOL_EXPOSURE_MODE = stringPreferencesKey("tool_exposure_mode")
            val ALLOWED_PACKAGES = stringSetPreferencesKey("tool_exposure_allowed_packages")
            val HIDDEN_FUNCTIONS = stringSetPreferencesKey("tool_exposure_hidden_functions")
            val TOOL_POLICIES = stringPreferencesKey("tool_policies")
            val ALWAYS_ALLOWED_FUNCTIONS = stringSetPreferencesKey("tool_always_allowed_functions")
            val AGENT_LOOP_LIMITS = stringPreferencesKey("agent_loop_limits")
            val DIAGNOSTICS_SETTINGS = stringPreferencesKey("diagnostics_settings")
            val CONFIRMATION_RULES = stringPreferencesKey("confirmation_rules")
            val USER_DATA_POLICY = stringPreferencesKey("user_data_policy")
        }

        override val userDataPolicy: Flow<AppFunctionDataPolicy> =
            dataStore.data.map { preferences ->
                preferences[PreferencesKeys.USER_DATA_POLICY]?.let {
                    try {
                        AppFunctionDataPolicy.parse(it)
                    } catch (e: SerializationException) {
                        UNREADABLE_USER_POLICY
                    } catch (e: IllegalArgumentException) {
                        UNREADABLE_USER_POLICY
                    }
                } ?: AppFunctionDataPolicy.OPEN
            }

        override val dataPolicy: Flow<AppFunctionDataPolicy> =
            userDataPolicy.map { user -> bundledDataPolicy.policy().stricterWith(user) }

        override suspend fun bundledDataPolicy(): AppFunctionDataPolicy = bundledDataPolicy.policy()

        override suspend fun setUserDataPolicy(policy: AppFunctionDataPolicy) {
            dataStore.edit { it[PreferencesKeys.USER_DATA_POLICY] = AppFunctionDataPolicy.encode(policy) }
        }

        override val geminiImagePromptsAllowed: Flow<Boolean> =
            dataStore.data.map { preferences -> preferences[PreferencesKeys.GEMINI_IMAGE_PROMPTS_ALLOWED] ?: false }

        override suspend fun setGeminiImagePromptsAllowed(allowed: Boolean) {
            dataStore.edit { preferences -> preferences[PreferencesKeys.GEMINI_IMAGE_PROMPTS_ALLOWED] = allowed }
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

        override val agentLoopLimits: Flow<AgentLoopLimits> =
            dataStore.data.map { preferences ->
                try {
                    preferences[PreferencesKeys.AGENT_LOOP_LIMITS]?.let { policyJson.decodeFromString<AgentLoopLimits>(it).validated() }
                } catch (e: SerializationException) {
                    null
                } ?: AgentLoopLimits()
            }

        override suspend fun setAgentLoopLimits(limits: AgentLoopLimits) {
            dataStore.edit { preferences ->
                preferences[PreferencesKeys.AGENT_LOOP_LIMITS] = policyJson.encodeToString(limits.validated())
            }
        }

        override val diagnosticsSettings: Flow<DiagnosticsSettings> =
            dataStore.data.map { preferences ->
                try {
                    preferences[PreferencesKeys.DIAGNOSTICS_SETTINGS]?.let {
                        policyJson.decodeFromString<DiagnosticsSettings>(
                            it,
                        ).validated()
                    }
                } catch (e: SerializationException) {
                    null
                } ?: DiagnosticsSettings()
            }

        override suspend fun setDiagnosticsSettings(settings: DiagnosticsSettings) {
            dataStore.edit { preferences ->
                preferences[PreferencesKeys.DIAGNOSTICS_SETTINGS] = policyJson.encodeToString(settings.validated())
            }
        }

        override val toolPolicies: Flow<ToolPolicySettings> =
            dataStore.data.map { preferences ->
                ToolPolicySettings(
                    overrides = decodePolicies(preferences[PreferencesKeys.TOOL_POLICIES]),
                    alwaysAllowed =
                        preferences[PreferencesKeys.ALWAYS_ALLOWED_FUNCTIONS].orEmpty().mapNotNullTo(mutableSetOf(), ToolRef::fromKey),
                )
            }

        override suspend fun setToolAlwaysAllowed(
            function: ToolRef,
            allowed: Boolean,
        ) {
            dataStore.edit { preferences ->
                val current = preferences[PreferencesKeys.ALWAYS_ALLOWED_FUNCTIONS] ?: emptySet()
                preferences[PreferencesKeys.ALWAYS_ALLOWED_FUNCTIONS] = if (allowed) current + function.key else current - function.key
            }
        }

        override suspend fun setToolPolicy(
            function: ToolRef,
            policy: ToolPolicy,
        ) {
            updatePolicies { it + (function to policy) }
        }

        override suspend fun clearToolPolicy(function: ToolRef) {
            updatePolicies { it - function }
        }

        override val confirmationRules: Flow<ConfirmationRules> =
            dataStore.data.map { preferences ->
                try {
                    preferences[PreferencesKeys.CONFIRMATION_RULES]?.let { policyJson.decodeFromString<ConfirmationRules>(it) }
                } catch (e: SerializationException) {
                    null
                } ?: ConfirmationRules()
            }

        override suspend fun setConfirmationRules(rules: ConfirmationRules) {
            dataStore.edit { preferences ->
                preferences[PreferencesKeys.CONFIRMATION_RULES] = policyJson.encodeToString(rules)
            }
        }

        private suspend fun updatePolicies(change: (Map<ToolRef, ToolPolicy>) -> Map<ToolRef, ToolPolicy>) {
            dataStore.edit { preferences ->
                val updated = change(decodePolicies(preferences[PreferencesKeys.TOOL_POLICIES]))
                preferences[PreferencesKeys.TOOL_POLICIES] =
                    policyJson.encodeToString(updated.entries.associate { (ref, policy) -> ref.key to StoredToolPolicy.of(policy) })
            }
        }

        private fun decodePolicies(stored: String?): Map<ToolRef, ToolPolicy> {
            if (stored.isNullOrEmpty()) return emptyMap()
            return try {
                policyJson.decodeFromString<Map<String, StoredToolPolicy>>(stored).mapNotNull { (key, policy) ->
                    ToolRef.fromKey(key)?.let { it to policy.toPolicy() }
                }.toMap()
            } catch (e: SerializationException) {
                emptyMap()
            }
        }

        private companion object {
            val policyJson = Json { ignoreUnknownKeys = true }
        }
    }

/**
 * A stored [ToolPolicy]. [sideEffect] is how classifications were written before risk categories: a
 * function marked read-only stays read-only, and one only marked side-effecting was never classified.
 */
@Serializable
private data class StoredToolPolicy(
    val risk: String? = null,
    val sideEffect: String? = null,
    val parallelSafe: Boolean = false,
    val requiresConfirmation: Boolean = false,
    val idempotencyKeyParameter: String? = null,
    val note: String? = null,
) {
    fun toPolicy(): ToolPolicy {
        val category =
            RiskCategory.entries.firstOrNull { it.name == risk }
                ?: if (risk == null && sideEffect == LEGACY_READ_ONLY) RiskCategory.READ_ONLY else RiskCategory.UNKNOWN
        return ToolPolicy(
            risk = category,
            parallelSafe = parallelSafe && category == RiskCategory.READ_ONLY,
            requiresConfirmation = requiresConfirmation,
            idempotencyKeyParameter = idempotencyKeyParameter,
            note = note,
        )
    }

    companion object {
        private const val LEGACY_READ_ONLY = "READ_ONLY"

        fun of(policy: ToolPolicy) =
            StoredToolPolicy(
                risk = policy.risk.name,
                parallelSafe = policy.parallelSafe,
                requiresConfirmation = policy.requiresConfirmation,
                idempotencyKeyParameter = policy.idempotencyKeyParameter,
                note = policy.note,
            )
    }
}

/** A stored policy that can't be read limits everything, since the person asked for limits and they must not vanish. */
private val UNREADABLE_USER_POLICY = AssetBundledDataPolicySource.FAIL_CLOSED
