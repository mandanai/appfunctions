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
package com.example.appfunctions.agent.ui.screens.agentdemo

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.ServiceTier
import com.example.appfunctions.agent.domain.FULL_TEST_CAPABILITIES
import com.example.appfunctions.agent.domain.FakeLlmProvider
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.domain.execution.AgentLoopLimits
import com.example.appfunctions.agent.domain.execution.LimitField
import com.example.appfunctions.agent.domain.providers.DiagnosticScope
import com.example.appfunctions.agent.domain.providers.ManageProviderProfilesUseCase
import com.example.appfunctions.agent.domain.providers.ProfileStatus
import com.example.appfunctions.agent.domain.providers.RunConnectionDiagnosticsUseCase
import com.example.appfunctions.agent.domain.providers.SyntheticTestTool
import com.example.appfunctions.agent.domain.providers.TestOutcome
import com.example.appfunctions.agent.domain.tools.AppFunctionSchemaMapper
import com.example.appfunctions.agent.domain.tools.BuildToolSetUseCase
import com.example.appfunctions.agent.llm.configuration.AuthHeader
import com.example.appfunctions.agent.llm.configuration.BuiltInGeminiKey
import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.DefaultProviderResolver
import com.example.appfunctions.agent.llm.configuration.FakeCredentialRepository
import com.example.appfunctions.agent.llm.configuration.FakeProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.llm.core.ModelInfo
import com.example.appfunctions.agent.llm.core.ModelProbeResult
import com.example.appfunctions.agent.llm.gemini.live.GeminiLiveVoice
import com.example.appfunctions.agent.security.TransportPolicy
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private lateinit var settings: FakeSettingsRepository
    private lateinit var profiles: FakeProviderProfileRepository
    private lateinit var credentials: FakeCredentialRepository
    private lateinit var viewModel: SettingsViewModel
    private lateinit var factory: LlmProviderFactory
    private val testDispatcher = UnconfinedTestDispatcher()

    private val geminiRef = CredentialRef(ProviderProfile.DEFAULT_GEMINI_ID)
    private val local =
        ProviderProfile(
            id = "local",
            displayName = "Local",
            providerType = LlmProviderName.OPENAI_COMPATIBLE,
            baseUrl = "http://localhost:11434/v1",
            modelId = "llama3",
            authHeader = AuthHeader.None,
            allowCleartextHttp = true,
        )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        settings = FakeSettingsRepository()
        profiles = FakeProviderProfileRepository()
        credentials = FakeCredentialRepository()
        val devPolicy = TransportPolicy(cleartextAvailable = true)
        val resolver = DefaultProviderResolver(profiles, credentials, BuiltInGeminiKey(null), devPolicy)
        factory = mockk()
        val manage = ManageProviderProfilesUseCase(profiles, credentials, resolver, factory, BuiltInGeminiKey(null), devPolicy)
        val diagnostics =
            RunConnectionDiagnosticsUseCase(manage, factory, SyntheticTestTool(BuildToolSetUseCase(AppFunctionSchemaMapper())))
        viewModel = SettingsViewModel(settings, manage, diagnostics)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun TestScope.state(): SettingsUiState {
        val job = backgroundScope.launch { viewModel.uiState.collect {} }
        testScheduler.advanceUntilIdle()
        return viewModel.uiState.value.also { job.cancel() }
    }

    @Test
    fun setServiceTier_updatesRepository() =
        runTest {
            val job = backgroundScope.launch { viewModel.uiState.collect {} }

            viewModel.setServiceTier(ServiceTier.PRIORITY)
            testScheduler.advanceUntilIdle()

            assertEquals(ServiceTier.PRIORITY, viewModel.uiState.value.serviceTier)
            job.cancel()
        }

    @Test
    fun setAgentLoopLimit_changesOnlyThatLimitAndRestoreBringsBackTheDefaults() =
        runTest {
            val job = backgroundScope.launch { viewModel.uiState.collect {} }

            viewModel.setAgentLoopLimit(LimitField.TOOL_CALLS, 12)
            testScheduler.advanceUntilIdle()
            val changed = viewModel.uiState.value.agentLoopLimits
            assertEquals(12, changed.maxToolCallsPerTurn)
            assertEquals(AgentLoopLimits().maxModelRounds, changed.maxModelRounds)

            viewModel.restoreAgentLoopLimits()
            testScheduler.advanceUntilIdle()
            assertEquals(AgentLoopLimits(), viewModel.uiState.value.agentLoopLimits)
            job.cancel()
        }

    @Test
    fun setGeminiLiveVoice_updatesRepository() =
        runTest {
            val job = backgroundScope.launch { viewModel.uiState.collect {} }
            assertEquals(GeminiLiveVoice.ZEPHYR, viewModel.uiState.value.geminiLiveVoice)

            viewModel.setGeminiLiveVoice(GeminiLiveVoice.AOEDE)
            testScheduler.advanceUntilIdle()

            assertEquals(GeminiLiveVoice.AOEDE, viewModel.uiState.value.geminiLiveVoice)
            job.cancel()
        }

    @Test
    fun providers_startWithTheBuiltInGeminiProfileActiveAndMissingItsCredential() =
        runTest {
            val item = state().providers.single()

            assertEquals(ProviderProfile.DEFAULT_GEMINI_ID, item.profile.id)
            assertEquals(true, item.isActive)
            assertEquals(ProfileStatus.CREDENTIAL_MISSING, item.status)
        }

    @Test
    fun providers_showEachProfilesStatus() =
        runTest {
            credentials.put(geminiRef, Secret("key"))
            profiles.upsert(local)
            profiles.upsert(local.copy(id = "broken", displayName = "Broken", baseUrl = "http://example.com/v1"))

            val byId = state().providers.associate { it.profile.id to it.status }

            assertEquals(
                mapOf(
                    ProviderProfile.DEFAULT_GEMINI_ID to ProfileStatus.READY,
                    "local" to ProfileStatus.READY,
                    "broken" to ProfileStatus.INCOMPLETE,
                ),
                byId,
            )
        }

    @Test
    fun setActiveProvider_movesTheActiveMarker() =
        runTest {
            profiles.upsert(local)

            viewModel.setActiveProvider("local")

            assertEquals(listOf("local"), state().providers.filter { it.isActive }.map { it.profile.id })
        }

    @Test
    fun restoreDefaultGemini_resetsItAndMakesItActiveKeepingItsKey() =
        runTest {
            credentials.put(geminiRef, Secret("key"))
            profiles.upsert(ProviderProfile.defaultGemini().copy(temperature = 0.9))
            profiles.upsert(local)
            profiles.setActive("local")

            viewModel.restoreDefaultGemini()

            val items = state().providers
            assertNull(items.first { it.profile.isBuiltIn }.profile.temperature)
            assertEquals(listOf(ProviderProfile.DEFAULT_GEMINI_ID), items.filter { it.isActive }.map { it.profile.id })
            assertEquals("key", credentials.get(geminiRef)?.reveal())
        }

    @Test
    fun clearAllCredentials_leavesTheProfilesButMakesThemUnusable() =
        runTest {
            credentials.put(geminiRef, Secret("key"))
            assertEquals(ProfileStatus.READY, state().providers.single().status)

            viewModel.clearAllCredentials()

            val item = state().providers.single()
            assertEquals(ProfileStatus.CREDENTIAL_MISSING, item.status)
            assertNull(credentials.get(geminiRef))
        }

    @Test
    fun checkProviderConnection_recordsTheResultForTheListAndNeverAsksAModel() =
        runTest {
            profiles.upsert(local)
            val provider = FakeLlmProvider().apply { modelsResult = ModelDiscoveryResult.Success(listOf(ModelInfo("llama3"))) }
            every { factory.create(any()) } returns provider

            viewModel.checkProviderConnection("local")
            val item = state().providers.single { it.profile.id == "local" }

            assertEquals(TestOutcome.PASSED, item.lastTest?.outcome)
            assertEquals(DiagnosticScope.CHECK, item.lastTest?.scope)
            assertTrue(provider.requests.isEmpty())
            assertEquals(emptySet<String>(), viewModel.uiState.value.checkingProviders)
        }

    @Test
    fun aProfileNotChecked_hasNoLastTest() =
        runTest {
            profiles.upsert(local)

            assertNull(state().providers.single { it.profile.id == "local" }.lastTest)
        }

    @Test
    fun aProfileBeingChecked_isReportedUntilTheCheckEnds() =
        runTest {
            profiles.upsert(local)
            val gate = CompletableDeferred<Unit>()
            val provider = mockk<LlmProvider>()
            every { provider.capabilitiesFor(any()) } returns FULL_TEST_CAPABILITIES
            coEvery { provider.probeModels() } coAnswers {
                gate.await()
                ModelProbeResult.Listed(listOf("llama3"))
            }
            every { factory.create(any()) } returns provider
            val job = backgroundScope.launch { viewModel.uiState.collect {} }

            viewModel.checkProviderConnection("local")
            testScheduler.advanceUntilIdle()
            assertEquals(setOf("local"), viewModel.uiState.value.checkingProviders)

            gate.complete(Unit)
            testScheduler.advanceUntilIdle()
            assertEquals(emptySet<String>(), viewModel.uiState.value.checkingProviders)
            job.cancel()
        }

    @Test
    fun duplicateAndDeleteProvider_changeTheList() =
        runTest {
            profiles.upsert(local)

            viewModel.duplicateProvider("local")
            assertEquals(2, state().providers.count { it.profile.providerType == LlmProviderName.OPENAI_COMPATIBLE })

            viewModel.deleteProvider("local")
            assertNull(state().providers.find { it.profile.id == "local" })
        }
}
