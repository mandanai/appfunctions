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
import com.example.appfunctions.agent.data.SettingsRepository
import com.example.appfunctions.agent.domain.FakeLlmProvider
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.llm.configuration.OpenAiSettings
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.core.ConnectionTestResult
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.security.BaseUrlValidator
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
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
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeRepository = FakeSettingsRepository()
        viewModel = SettingsViewModel(fakeRepository, llmProviderFactory)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun uiState_reflectsRepositoryValues() =
        runTest {
            fakeRepository.setGeminiApiKey("gemini_key")
            fakeRepository.setSelectedProvider(LlmProviderName.GEMINI)

            // Recreate ViewModel to trigger init load
            viewModel = SettingsViewModel(fakeRepository, llmProviderFactory)

            val job = backgroundScope.launch { viewModel.uiState.collect {} }
            testScheduler.advanceUntilIdle()

            assertEquals("gemini_key", viewModel.geminiApiKeyState.text.toString())

            val uiState = viewModel.uiState.value
            assertEquals(LlmProviderName.GEMINI, uiState.selectedProvider)

            job.cancel()
        }

    @Test
    fun updateGeminiApiKey_updatesRepository() =
        runTest {
            val job = backgroundScope.launch { viewModel.uiState.collect {} }

            Snapshot.withMutableSnapshot {
                viewModel.geminiApiKeyState.edit { replace(0, length, "new_gemini_key") }
            }
            Snapshot.sendApplyNotifications()
            yield()

            viewModel.saveSettings()

            testScheduler.advanceUntilIdle()

            assertEquals("new_gemini_key", fakeRepository.geminiApiKey.first())

            job.cancel()
        }

    @Test
    fun setSelectedProvider_updatesRepository() =
        runTest {
            val job = backgroundScope.launch { viewModel.uiState.collect {} }

            viewModel.setSelectedProvider(LlmProviderName.GEMINI)

            testScheduler.advanceUntilIdle()

            val uiState = viewModel.uiState.value
            assertEquals(LlmProviderName.GEMINI, uiState.selectedProvider)

            job.cancel()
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
            assertEquals(ProviderConfiguration.OpenAiCompatible("http://localhost:11434/v1", null, "llama3"), configuration.captured)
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
    fun saveSettings_afterLoading_persistsTheTrimmedOpenAiSettings() =
        runTest {
            fakeRepository.setOpenAiSettings(OpenAiSettings("https://stored.example.com/v1", "stored-key", "stored-model"))
            viewModel = SettingsViewModel(fakeRepository, llmProviderFactory)
            testScheduler.advanceUntilIdle()
            assertEquals("https://stored.example.com/v1", viewModel.openAiBaseUrlState.text.toString())

            viewModel.openAiApiKeyState.setTextAndPlaceCursorAtEnd("")
            viewModel.openAiDefaultModelState.setTextAndPlaceCursorAtEnd("  new-model ")
            viewModel.saveSettings()
            testScheduler.advanceUntilIdle()

            assertEquals(OpenAiSettings("https://stored.example.com/v1", null, "new-model"), fakeRepository.openAiSettings.first())
        }

    @Test
    fun saveSettings_beforeTheStoredSettingsLoaded_keepsThem() =
        runTest {
            val slowRepository = FakeSettingsRepository()
            slowRepository.setOpenAiSettings(OpenAiSettings("https://stored.example.com/v1", "stored-key", null))
            val neverLoads =
                object : SettingsRepository by slowRepository {
                    override val openAiSettings: Flow<OpenAiSettings> = emptyFlow()
                }
            viewModel = SettingsViewModel(neverLoads, llmProviderFactory)

            viewModel.saveSettings()
            testScheduler.advanceUntilIdle()

            assertEquals(OpenAiSettings("https://stored.example.com/v1", "stored-key", null), slowRepository.openAiSettings.first())
        }
}
