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

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshots.Snapshot
import com.example.appfunctions.agent.data.GeminiLiveVoice
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.ServiceTier
import com.example.appfunctions.agent.domain.FakeLlmProvider
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.CredentialRepository
import com.example.appfunctions.agent.llm.configuration.FakeCredentialRepository
import com.example.appfunctions.agent.llm.configuration.FakeProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderTimeouts
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.core.ConnectionTestResult
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.security.BaseUrlValidator
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val llmProviderFactory: LlmProviderFactory = mockk()
    private lateinit var viewModel: SettingsViewModel
    private lateinit var fakeRepository: FakeSettingsRepository
    private lateinit var profiles: FakeProviderProfileRepository
    private lateinit var credentials: FakeCredentialRepository
    private val testDispatcher = UnconfinedTestDispatcher()

    private val geminiRef = CredentialRef(ProviderProfile.DEFAULT_GEMINI_ID)
    private val openAiId = ProviderProfile.DEFAULT_OPENAI_COMPATIBLE_ID
    private val openAiRef = CredentialRef(openAiId)

    private fun storedOpenAiProfile(
        baseUrl: String = "https://stored.example.com/v1",
        model: String? = "stored-model",
        withCredential: Boolean = true,
    ) = ProviderProfile(
        id = openAiId,
        displayName = LlmProviderName.OPENAI_COMPATIBLE.displayName,
        providerType = LlmProviderName.OPENAI_COMPATIBLE,
        baseUrl = baseUrl,
        modelId = model,
        credentialRef = openAiRef.takeIf { withCredential },
    )

    private fun newViewModel(credentialRepository: CredentialRepository = credentials) =
        SettingsViewModel(fakeRepository, llmProviderFactory, profiles, credentialRepository)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeRepository = FakeSettingsRepository()
        profiles = FakeProviderProfileRepository()
        credentials = FakeCredentialRepository()
        viewModel = newViewModel()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun uiState_reflectsStoredValues() =
        runTest {
            credentials.put(geminiRef, Secret("gemini_key"))

            // Recreate ViewModel to trigger init load
            viewModel = newViewModel()

            val job = backgroundScope.launch { viewModel.uiState.collect {} }
            testScheduler.advanceUntilIdle()

            assertEquals("gemini_key", viewModel.geminiApiKeyState.text.toString())
            assertEquals(LlmProviderName.GEMINI, viewModel.uiState.value.selectedProvider)

            job.cancel()
        }

    @Test
    fun uiState_selectedProviderFollowsTheActiveProfile() =
        runTest {
            profiles.upsert(storedOpenAiProfile())
            profiles.setActive(openAiId)
            val job = backgroundScope.launch { viewModel.uiState.collect {} }
            testScheduler.advanceUntilIdle()

            assertEquals(LlmProviderName.OPENAI_COMPATIBLE, viewModel.uiState.value.selectedProvider)

            job.cancel()
        }

    @Test
    fun updateGeminiApiKey_storesTheTrimmedCredential() =
        runTest {
            val job = backgroundScope.launch { viewModel.uiState.collect {} }

            Snapshot.withMutableSnapshot {
                viewModel.geminiApiKeyState.edit { replace(0, length, " new_gemini_key ") }
            }
            Snapshot.sendApplyNotifications()
            yield()

            viewModel.saveSettings()

            testScheduler.advanceUntilIdle()

            assertEquals("new_gemini_key", credentials.get(geminiRef)?.reveal())

            job.cancel()
        }

    @Test
    fun saveSettings_withUnchangedKeys_doesNotRewriteTheCredentials() =
        runTest {
            credentials.put(geminiRef, Secret("gemini_key"))
            credentials.put(openAiRef, Secret("stored-key"))
            profiles.upsert(storedOpenAiProfile())
            viewModel = newViewModel()
            testScheduler.advanceUntilIdle()
            val writesBefore = credentials.putCount

            viewModel.saveSettings()
            testScheduler.advanceUntilIdle()
            viewModel.saveSettings()
            testScheduler.advanceUntilIdle()

            assertEquals(writesBefore, credentials.putCount)
        }

    @Test
    fun clearingTheGeminiApiKey_deletesTheCredential() =
        runTest {
            credentials.put(geminiRef, Secret("gemini_key"))
            viewModel = newViewModel()
            viewModel.geminiApiKeyState.setTextAndPlaceCursorAtEnd("")

            viewModel.saveSettings()
            testScheduler.advanceUntilIdle()

            assertNull(credentials.get(geminiRef))
        }

    @Test
    fun setServiceTier_updatesRepository() =
        runTest {
            val job = backgroundScope.launch { viewModel.uiState.collect {} }

            viewModel.setServiceTier(ServiceTier.PRIORITY)

            testScheduler.advanceUntilIdle()

            val uiState = viewModel.uiState.value
            assertEquals(ServiceTier.PRIORITY, uiState.serviceTier)

            job.cancel()
        }

    @Test
    fun setGeminiLiveVoice_updatesRepository() =
        runTest {
            val job = backgroundScope.launch { viewModel.uiState.collect {} }

            assertEquals(GeminiLiveVoice.ZEPHYR, viewModel.uiState.value.geminiLiveVoice)

            viewModel.setGeminiLiveVoice(GeminiLiveVoice.AOEDE)

            testScheduler.advanceUntilIdle()

            val uiState = viewModel.uiState.value
            assertEquals(GeminiLiveVoice.AOEDE, uiState.geminiLiveVoice)

            job.cancel()
        }

    private suspend fun TestScope.runConnectionTest(
        baseUrl: String,
        apiKey: String = "",
        model: String = "",
    ): ConnectionTestUiState {
        val job = backgroundScope.launch { viewModel.uiState.collect {} }
        viewModel.openAiBaseUrlState.setTextAndPlaceCursorAtEnd(baseUrl)
        viewModel.openAiApiKeyState.setTextAndPlaceCursorAtEnd(apiKey)
        viewModel.openAiDefaultModelState.setTextAndPlaceCursorAtEnd(model)
        viewModel.testOpenAiConnection()
        testScheduler.advanceUntilIdle()
        return viewModel.uiState.value.openAiConnectionTest.also { job.cancel() }
    }

    @Test
    fun testOpenAiConnection_success_testsTheTrimmedNormalizedConfiguration() =
        runTest {
            val configuration = slot<ProviderConfiguration>()
            val provider = FakeLlmProvider().apply { connectionResult = ConnectionTestResult.Success(42) }
            every { llmProviderFactory.create(capture(configuration)) } returns provider

            val state = runConnectionTest("http://localhost:11434/v1/", apiKey = "  ", model = " llama3 ")

            assertEquals(ConnectionTestUiState.Success(42), state)
            val expectedProfile = storedOpenAiProfile(baseUrl = "http://localhost:11434/v1", model = "llama3", withCredential = false)
            assertEquals(ProviderConfiguration.OpenAiCompatible(expectedProfile, "http://localhost:11434/v1", null), configuration.captured)
        }

    @Test
    fun testOpenAiConnection_passesTheTypedKeyAsASecretWithoutStoringIt() =
        runTest {
            val configuration = slot<ProviderConfiguration>()
            every { llmProviderFactory.create(capture(configuration)) } returns FakeLlmProvider()

            runConnectionTest("https://api.openai.com/v1", apiKey = " sk-typed ")

            assertEquals(Secret("sk-typed"), configuration.captured.apiKey)
            assertNull(credentials.get(openAiRef))
        }

    @Test
    fun testOpenAiConnection_invalidUrl_failsWithoutCreatingAProvider() =
        runTest {
            val state = runConnectionTest("http://example.com/v1")

            assertEquals(ConnectionTestUiState.Failure(FailureReason.InvalidUrl(BaseUrlValidator.Problem.CLEARTEXT_NOT_ALLOWED)), state)
            verify(exactly = 0) { llmProviderFactory.create(any()) }
        }

    @Test
    fun testOpenAiConnection_openAiWithoutKey_failsWithoutCreatingAProvider() =
        runTest {
            val state = runConnectionTest("https://api.openai.com/v1")

            assertEquals(ConnectionTestUiState.Failure(FailureReason.MissingApiKey), state)
            verify(exactly = 0) { llmProviderFactory.create(any()) }
        }

    @Test
    fun testOpenAiConnection_providerFailure_showsItsMessage() =
        runTest {
            val provider = FakeLlmProvider().apply { connectionResult = ConnectionTestResult.Failure(LlmError.Authentication("bad key")) }
            every { llmProviderFactory.create(any()) } returns provider

            val state = runConnectionTest("https://api.openai.com/v1", apiKey = "sk-x")

            assertEquals(ConnectionTestUiState.Failure(FailureReason.Error("bad key")), state)
        }

    @Test
    fun baseUrlProblem_reportsWhatIsWrongOrNull() {
        assertEquals(null, viewModel.baseUrlProblem("https://example.com/v1"))
        assertEquals(BaseUrlValidator.Problem.BLANK, viewModel.baseUrlProblem(""))
    }

    @Test
    fun saveSettings_afterLoading_updatesTheStoredOpenAiProfileAndCredential() =
        runTest {
            profiles.upsert(storedOpenAiProfile().copy(timeouts = ProviderTimeouts(readMillis = 7_000)))
            credentials.put(openAiRef, Secret("stored-key"))
            viewModel = newViewModel()
            testScheduler.advanceUntilIdle()
            assertEquals("https://stored.example.com/v1", viewModel.openAiBaseUrlState.text.toString())
            assertEquals("stored-key", viewModel.openAiApiKeyState.text.toString())

            viewModel.openAiApiKeyState.setTextAndPlaceCursorAtEnd("")
            viewModel.openAiDefaultModelState.setTextAndPlaceCursorAtEnd("  new-model ")
            viewModel.saveSettings()
            testScheduler.advanceUntilIdle()

            val saved = profiles.get(openAiId)!!
            assertEquals("https://stored.example.com/v1", saved.baseUrl)
            assertEquals("new-model", saved.modelId)
            assertNull(saved.credentialRef)
            assertEquals(7_000L, saved.timeouts.readMillis)
            assertNull(credentials.get(openAiRef))
        }

    @Test
    fun saveSettings_withAKey_createsTheProfileWithItsCredential() =
        runTest {
            viewModel.openAiBaseUrlState.setTextAndPlaceCursorAtEnd("https://example.com/v1")
            viewModel.openAiApiKeyState.setTextAndPlaceCursorAtEnd(" sk-new ")

            viewModel.saveSettings()
            testScheduler.advanceUntilIdle()

            val saved = profiles.get(openAiId)!!
            assertEquals("https://example.com/v1", saved.baseUrl)
            assertEquals(openAiRef, saved.credentialRef)
            assertEquals("sk-new", credentials.get(openAiRef)?.reveal())
        }

    @Test
    fun saveSettings_withAnUntouchedForm_createsNoOpenAiProfile() =
        runTest {
            viewModel.saveSettings()
            testScheduler.advanceUntilIdle()

            assertNull(profiles.get(openAiId))
        }

    @Test
    fun saveSettings_beforeTheStoredSettingsLoaded_keepsThem() =
        runTest {
            profiles.upsert(storedOpenAiProfile())
            credentials.put(openAiRef, Secret("stored-key"))
            credentials.put(geminiRef, Secret("gemini_key"))
            val neverLoads =
                object : CredentialRepository by credentials {
                    override suspend fun get(ref: CredentialRef): Secret? = awaitCancellation()
                }
            viewModel = newViewModel(neverLoads)

            viewModel.saveSettings()
            testScheduler.advanceUntilIdle()

            assertEquals("stored-key", credentials.get(openAiRef)?.reveal())
            assertEquals("gemini_key", credentials.get(geminiRef)?.reveal())
            assertEquals(storedOpenAiProfile(), profiles.get(openAiId))
        }
}
