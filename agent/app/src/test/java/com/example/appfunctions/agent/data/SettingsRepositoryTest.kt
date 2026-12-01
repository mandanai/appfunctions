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
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsSettings
import com.example.appfunctions.agent.domain.execution.AgentLoopLimits
import com.example.appfunctions.agent.domain.policy.AppFunctionDataPolicy
import com.example.appfunctions.agent.domain.policy.DataRule
import com.example.appfunctions.agent.domain.policy.MetadataLevel
import com.example.appfunctions.agent.domain.policy.ResultLevel
import com.example.appfunctions.agent.domain.tools.ConfirmationRules
import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.domain.tools.ToolExposureMode
import com.example.appfunctions.agent.domain.tools.ToolExposureSettings
import com.example.appfunctions.agent.domain.tools.ToolPolicy
import com.example.appfunctions.agent.domain.tools.ToolPolicySettings
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.llm.gemini.live.GeminiLiveVoice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Unit tests for [DataStoreSettingsRepository] using a temporary file. */
class SettingsRepositoryTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var repository: DataStoreSettingsRepository

    @Before
    fun setUp() {
        dataStore =
            PreferenceDataStoreFactory.create(
                produceFile = { temporaryFolder.newFile("test_settings.preferences_pb") },
            )
        repository = DataStoreSettingsRepository(dataStore)
    }

    @Test
    fun serviceTier_defaultsToPriority() =
        runTest {
            val value = repository.serviceTier.first()
            assertEquals(ServiceTier.PRIORITY, value)
        }

    @Test
    fun setServiceTier_persistsValue() =
        runTest {
            repository.setServiceTier(ServiceTier.PRIORITY)
            val value = repository.serviceTier.first()
            assertEquals(ServiceTier.PRIORITY, value)
        }

    @Test
    fun geminiLiveVoice_defaultsToZephyr() =
        runTest {
            val value = repository.geminiLiveVoice.first()
            assertEquals(GeminiLiveVoice.ZEPHYR, value)
        }

    @Test
    fun setGeminiLiveVoice_persistsValue() =
        runTest {
            repository.setGeminiLiveVoice(GeminiLiveVoice.AOEDE)
            val value = repository.geminiLiveVoice.first()
            assertEquals(GeminiLiveVoice.AOEDE, value)
        }

    @Test
    fun geminiLiveVoice_unrecognizedStoredValue_fallsBackToDefault() =
        runTest {
            dataStore.edit { preferences ->
                preferences[stringPreferencesKey("gemini_live_voice")] = "UNRECOGNIZED_VOICE"
            }

            val value = repository.geminiLiveVoice.first()
            assertEquals(GeminiLiveVoice.DEFAULT, value)
        }

    @Test
    fun toolExposure_defaultsToOfferingEverything() =
        runTest {
            assertEquals(ToolExposureSettings(), repository.toolExposure.first())
        }

    @Test
    fun setToolExposureMode_persistsValue() =
        runTest {
            repository.setToolExposureMode(ToolExposureMode.ALLOWLIST)

            assertEquals(ToolExposureMode.ALLOWLIST, repository.toolExposure.first().mode)
        }

    @Test
    fun toolExposureMode_unrecognizedStoredValue_fallsBackToDefault() =
        runTest {
            dataStore.edit { preferences -> preferences[stringPreferencesKey("tool_exposure_mode")] = "SOMETHING_ELSE" }

            assertEquals(ToolExposureMode.ALL_DISCOVERED, repository.toolExposure.first().mode)
        }

    @Test
    fun setPackageAllowed_addsAndRemoves() =
        runTest {
            repository.setPackageAllowed("com.notes", true)
            repository.setPackageAllowed("com.chat", true)
            repository.setPackageAllowed("com.notes", false)

            assertEquals(setOf("com.chat"), repository.toolExposure.first().allowedPackages)
        }

    @Test
    fun setFunctionHidden_addsAndRemoves() =
        runTest {
            val send = ToolRef("com.chat", "com.chat.Svc#send")
            val create = ToolRef("com.notes", "create")
            repository.setFunctionHidden(send, true)
            repository.setFunctionHidden(create, true)
            repository.setFunctionHidden(create, false)

            assertEquals(setOf(send), repository.toolExposure.first().hiddenFunctions)
        }

    @Test
    fun hiddenFunctions_malformedStoredKeysAreIgnored() =
        runTest {
            dataStore.edit { preferences ->
                preferences[
                    stringSetPreferencesKey(
                        "tool_exposure_hidden_functions",
                    ),
                ] = setOf("com.notes/create", "no-separator", "/leading")
            }

            assertEquals(setOf(ToolRef("com.notes", "create")), repository.toolExposure.first().hiddenFunctions)
        }

    @Test
    fun currentExposurePolicy_leavesOutDisconnectedApps() =
        runTest {
            repository.setAppConnected("com.chat", false)

            val policy = repository.currentExposurePolicy()

            assertEquals(false, policy.permits(ToolRef("com.chat", "send")))
            assertEquals(true, policy.permits(ToolRef("com.notes", "create")))
        }

    @Test
    fun toolPolicies_defaultToNoOverrides() =
        runTest {
            assertEquals(ToolPolicySettings(), repository.toolPolicies.first())
        }

    @Test
    fun setToolPolicy_persistsAndClearingRemovesOnlyThatOverride() =
        runTest {
            val send = ToolRef("com.chat", "com.chat.Fns#send")
            val read = ToolRef("com.chat", "com.chat.Fns#read")
            val policy =
                ToolPolicy(
                    RiskCategory.READ_ONLY,
                    parallelSafe = true,
                    requiresConfirmation = false,
                    idempotencyKeyParameter = "key",
                    note = "Reads.",
                )

            repository.setToolPolicy(send, policy)
            repository.setToolPolicy(read, ToolPolicy(RiskCategory.SENSITIVE))
            assertEquals(mapOf(send to policy, read to ToolPolicy(RiskCategory.SENSITIVE)), repository.toolPolicies.first().overrides)

            repository.clearToolPolicy(send)
            assertEquals(mapOf(read to ToolPolicy(RiskCategory.SENSITIVE)), repository.toolPolicies.first().overrides)
        }

    @Test
    fun setToolPolicy_keepsAnExplicitUnknownDistinctFromNoOverride() =
        runTest {
            val send = ToolRef("com.chat", "com.chat.Fns#send")

            repository.setToolPolicy(send, ToolPolicy.DEFAULT)

            assertEquals(mapOf(send to ToolPolicy.DEFAULT), repository.toolPolicies.first().overrides)
        }

    @Test
    fun toolPolicies_readTheFormatSavedBeforeRiskCategories() =
        runTest {
            dataStore.edit {
                it[stringPreferencesKey("tool_policies")] =
                    """{"com.chat/read":{"sideEffect":"READ_ONLY","parallelSafe":true,"idempotencyKeyParameter":"key"},""" +
                    """"com.chat/send":{"sideEffect":"SIDE_EFFECTING","requiresConfirmation":true}}"""
            }

            val overrides = repository.toolPolicies.first().overrides

            assertEquals(
                ToolPolicy(RiskCategory.READ_ONLY, parallelSafe = true, idempotencyKeyParameter = "key"),
                overrides.getValue(ToolRef("com.chat", "read")),
            )
            assertEquals(
                ToolPolicy(RiskCategory.UNKNOWN, requiresConfirmation = true),
                overrides.getValue(ToolRef("com.chat", "send")),
            )
        }

    @Test
    fun toolPolicies_treatAnUnrecognisedRiskAsUnknown() =
        runTest {
            dataStore.edit { it[stringPreferencesKey("tool_policies")] = """{"com.chat/send":{"risk":"HARMLESS","parallelSafe":true}}""" }

            assertEquals(ToolPolicy(RiskCategory.UNKNOWN), repository.toolPolicies.first().overrides.getValue(ToolRef("com.chat", "send")))
        }

    @Test
    fun confirmationRules_defaultPersistAndIgnoreUnreadableData() =
        runTest {
            assertEquals(ConfirmationRules(readOnly = false, stateChanging = true), repository.confirmationRules.first())

            repository.setConfirmationRules(ConfirmationRules(readOnly = true, stateChanging = false))
            assertEquals(ConfirmationRules(readOnly = true, stateChanging = false), repository.confirmationRules.first())

            dataStore.edit { it[stringPreferencesKey("confirmation_rules")] = "{{" }
            assertEquals(ConfirmationRules(), repository.confirmationRules.first())
        }

    @Test
    fun toolPolicies_ignoreStoredDataThatCannotBeRead() =
        runTest {
            dataStore.edit { it[stringPreferencesKey("tool_policies")] = "not json" }

            assertEquals(ToolPolicySettings(), repository.toolPolicies.first())
        }

    @Test
    fun agentLoopLimits_defaultAndPersistAndAreBoundedOnTheWayIn() =
        runTest {
            assertEquals(AgentLoopLimits(), repository.agentLoopLimits.first())

            repository.setAgentLoopLimits(AgentLoopLimits(maxModelRounds = 7, maxToolCallsPerTurn = 100_000))

            val stored = repository.agentLoopLimits.first()
            assertEquals(7, stored.maxModelRounds)
            assertEquals(500, stored.maxToolCallsPerTurn)
        }

    @Test
    fun agentLoopLimits_ignoreStoredDataThatCannotBeRead() =
        runTest {
            dataStore.edit { it[stringPreferencesKey("agent_loop_limits")] = "{{" }

            assertEquals(AgentLoopLimits(), repository.agentLoopLimits.first())
        }

    @Test
    fun diagnosticsSettings_defaultToOnForAWeekAndAreBoundedOnTheWayIn() =
        runTest {
            assertEquals(DiagnosticsSettings(enabled = true, retentionDays = 7, maxRuns = 200), repository.diagnosticsSettings.first())

            repository.setDiagnosticsSettings(DiagnosticsSettings(enabled = false, retentionDays = 400, maxRuns = 1))

            val stored = repository.diagnosticsSettings.first()
            assertEquals(false, stored.enabled)
            assertEquals(DiagnosticsSettings.MAX_RETENTION_DAYS, stored.retentionDays)
            assertEquals(DiagnosticsSettings.MIN_RUNS, stored.maxRuns)
        }

    @Test
    fun diagnosticsSettings_ignoreStoredDataThatCannotBeRead() =
        runTest {
            dataStore.edit { it[stringPreferencesKey("diagnostics_settings")] = "{{" }

            assertEquals(DiagnosticsSettings(), repository.diagnosticsSettings.first())
        }

    private val notes = "com.example.notes"

    @Test
    fun dataPolicy_defaultsToNoLimits_andImagePromptsToOff() =
        runTest {
            assertEquals(AppFunctionDataPolicy.OPEN, repository.dataPolicy.first())
            assertEquals(false, repository.geminiImagePromptsAllowed.first())
        }

    @Test
    fun userDataPolicy_isSavedAndCombinedWithTheShippedOne() =
        runTest {
            val shipped = AppFunctionDataPolicy(packages = mapOf(notes to DataRule(metadata = MetadataLevel.MINIMAL)))
            val withShipped = DataStoreSettingsRepository(dataStore, { shipped })
            val mine = AppFunctionDataPolicy(packages = mapOf(notes to DataRule(results = ResultLevel.STATUS_ONLY)))

            withShipped.setUserDataPolicy(mine)

            assertEquals(mine, withShipped.userDataPolicy.first())
            assertEquals(shipped, withShipped.bundledDataPolicy())
            val effective = withShipped.dataPolicy.first().ruleFor(notes, "list")
            assertEquals(MetadataLevel.MINIMAL, effective.metadata)
            assertEquals(ResultLevel.STATUS_ONLY, effective.results)
        }

    @Test
    fun userDataPolicy_cannotRelaxTheShippedLimits() =
        runTest {
            val shipped = AppFunctionDataPolicy(packages = mapOf(notes to DataRule(results = ResultLevel.STATUS_ONLY)))
            val withShipped = DataStoreSettingsRepository(dataStore, { shipped })

            withShipped.setUserDataPolicy(AppFunctionDataPolicy(packages = mapOf(notes to DataRule(results = ResultLevel.FULL))))

            assertEquals(ResultLevel.STATUS_ONLY, withShipped.dataPolicy.first().ruleFor(notes, "list").results)
        }

    @Test
    fun anUnreadableStoredPolicy_limitsEverythingInsteadOfNothing() =
        runTest {
            dataStore.edit { it[stringPreferencesKey("user_data_policy")] = "{ not json" }

            val effective = repository.dataPolicy.first()

            assertEquals(MetadataLevel.NONE, effective.ruleFor(notes, "list").metadata)
            assertEquals(ResultLevel.STATUS_ONLY, effective.ruleFor(notes, "list").results)
        }

    @Test
    fun imagePromptsToGemini_canBeAllowedAndWithdrawn() =
        runTest {
            repository.setGeminiImagePromptsAllowed(true)
            assertEquals(true, repository.geminiImagePromptsAllowed.first())

            repository.setGeminiImagePromptsAllowed(false)
            assertEquals(false, repository.geminiImagePromptsAllowed.first())
        }
}
