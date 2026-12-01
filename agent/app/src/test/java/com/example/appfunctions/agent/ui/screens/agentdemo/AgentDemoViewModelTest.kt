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

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.example.appfunctions.agent.MainActivity
import com.example.appfunctions.agent.data.LlmModel
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.db.entities.MessageEntity
import com.example.appfunctions.agent.data.db.entities.MessageProcessingStatus
import com.example.appfunctions.agent.data.db.entities.MessageRole
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.domain.ActiveLiveSession
import com.example.appfunctions.agent.domain.AgentOrchestrator
import com.example.appfunctions.agent.domain.AgentStatus
import com.example.appfunctions.agent.domain.LiveAgentOrchestrator
import com.example.appfunctions.agent.domain.LiveAgentStatus
import com.example.appfunctions.agent.domain.LiveLlmProvider
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.domain.appfunction.GetAppFunctionsParams
import com.example.appfunctions.agent.domain.appfunction.GetAppFunctionsUseCase
import com.example.appfunctions.agent.domain.appfunction.GetInstalledAppsUseCase
import com.example.appfunctions.agent.domain.chat.GetChatHistoryUseCase
import com.example.appfunctions.agent.domain.chat.ManageThreadsUseCase
import com.example.appfunctions.agent.domain.chat.ObserveToolCallsUseCase
import com.example.appfunctions.agent.domain.chat.SendMessageUseCase
import com.example.appfunctions.agent.domain.chat.ToolCallRecord
import com.example.appfunctions.agent.domain.chat.ToolCallState
import com.example.appfunctions.agent.domain.execution.AllowToolAlwaysUseCase
import com.example.appfunctions.agent.domain.execution.ConfirmationState
import com.example.appfunctions.agent.domain.execution.ObserveConfirmationsUseCase
import com.example.appfunctions.agent.domain.execution.ResolveConfirmationUseCase
import com.example.appfunctions.agent.domain.live.CheckAudioPermissionUseCase
import com.example.appfunctions.agent.domain.live.CheckVoiceServiceActiveUseCase
import com.example.appfunctions.agent.domain.pendingintent.ConsumePendingIntentUseCase
import com.example.appfunctions.agent.domain.pendingintent.LaunchPendingIntentUseCase
import com.example.appfunctions.agent.domain.pendingintent.ObserveActivePendingIntentsUseCase
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.ProviderResolver
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.llm.core.ModelInfo
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AgentDemoViewModelTest {
    private val testDispatcher = UnconfinedTestDispatcher()
    private val viewModelStore = ViewModelStore()

    private lateinit var getChatHistoryUseCase: GetChatHistoryUseCase
    private lateinit var manageThreadsUseCase: ManageThreadsUseCase
    private lateinit var sendMessageUseCase: SendMessageUseCase
    private lateinit var agentOrchestrator: AgentOrchestrator
    private lateinit var liveAgentOrchestrator: LiveAgentOrchestrator
    private lateinit var checkAudioPermissionUseCase: CheckAudioPermissionUseCase
    private lateinit var checkVoiceServiceActiveUseCase: CheckVoiceServiceActiveUseCase
    private lateinit var profiles: ProviderProfileRepository
    private lateinit var llmProviderFactory: LlmProviderFactory
    private lateinit var llmProvider: LlmProvider
    private lateinit var providerResolver: ProviderResolver
    private lateinit var liveLlmProvider: LiveLlmProvider
    private lateinit var savedStateHandle: SavedStateHandle
    private lateinit var observeActivePendingIntentsUseCase: ObserveActivePendingIntentsUseCase
    private val observeConfirmationsUseCase: ObserveConfirmationsUseCase = mockk()
    private val resolveConfirmationUseCase: ResolveConfirmationUseCase = mockk(relaxed = true)
    private val allowToolAlwaysUseCase: AllowToolAlwaysUseCase = mockk(relaxed = true)
    private lateinit var launchPendingIntentUseCase: LaunchPendingIntentUseCase
    private lateinit var consumePendingIntentUseCase: ConsumePendingIntentUseCase
    private lateinit var getInstalledAppsUseCase: GetInstalledAppsUseCase
    private lateinit var getAppFunctionsUseCase: GetAppFunctionsUseCase

    private lateinit var viewModel: AgentDemoViewModel

    private val geminiProfile = ProviderProfile.defaultGemini()
    private val openAiProfile =
        ProviderProfile(
            id = "openai",
            displayName = "OpenAI",
            providerType = LlmProviderName.OPENAI_COMPATIBLE,
            baseUrl = "https://api.openai.com/v1",
        )

    private val testModelFlash = LlmModel(LlmProviderName.GEMINI, "gemini-2.5-flash")
    private val testModelPro = LlmModel(LlmProviderName.GEMINI, "gemini-2.5-pro")
    private val testModelLive = LlmModel(LlmProviderName.GEMINI, "gemini-3.8-live")

    private val threadsFlow = MutableStateFlow<List<ThreadEntity>>(emptyList())
    private val selectedProviderFlow = MutableStateFlow<LlmProviderName>(LlmProviderName.GEMINI)
    private val configurationsFlow =
        MutableStateFlow<List<ProviderConfiguration>>(listOf(geminiConfiguration("test-api-key")))
    private val agentStatusFlow = MutableStateFlow<AgentStatus>(AgentStatus.Idle)
    private val statusByThread = mutableMapOf<String, MutableStateFlow<AgentStatus>>()
    private val toolCallsFlow = MutableStateFlow<List<ToolCallRecord>>(emptyList())
    private lateinit var observeToolCallsUseCase: ObserveToolCallsUseCase
    private val activeLiveSessionFlow = MutableStateFlow<ActiveLiveSession?>(null)
    private val messagesFlow = MutableStateFlow<List<MessageEntity>>(emptyList())
    private val activePendingActionIdsFlow = MutableStateFlow<Set<String>>(emptySet())

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        getChatHistoryUseCase = mockk()
        manageThreadsUseCase = mockk()
        sendMessageUseCase = mockk()
        agentOrchestrator = mockk()
        liveAgentOrchestrator = mockk(relaxed = true)
        checkAudioPermissionUseCase = mockk()
        checkVoiceServiceActiveUseCase = mockk()
        profiles = mockk()
        llmProviderFactory = mockk()
        llmProvider = mockk()
        providerResolver = mockk()
        liveLlmProvider = mockk()
        savedStateHandle = SavedStateHandle()
        observeActivePendingIntentsUseCase = mockk()
        launchPendingIntentUseCase = mockk()
        consumePendingIntentUseCase = mockk(relaxed = true)
        getInstalledAppsUseCase = mockk()
        getAppFunctionsUseCase = mockk()

        every { getInstalledAppsUseCase() } returns emptyList()
        every {
            getAppFunctionsUseCase(GetAppFunctionsParams(includeInternalTools = false))
        } returns emptyFlow()

        every { manageThreadsUseCase.getThreads() } returns threadsFlow
        every { profiles.activeProfile } returns
            selectedProviderFlow.map { if (it == LlmProviderName.GEMINI) geminiProfile else openAiProfile }
        every { providerResolver.readyConfigurations() } returns configurationsFlow
        coEvery { providerResolver.profileFor(LlmProviderName.GEMINI) } returns geminiProfile
        coEvery { providerResolver.readyProfileFor(any()) } returns geminiProfile
        coEvery { providerResolver.profileFor(LlmProviderName.OPENAI_COMPATIBLE) } returns openAiProfile
        every { llmProviderFactory.create(any()) } returns llmProvider
        coEvery { llmProvider.listModels() } returns modelListing(testModelFlash, testModelPro)
        every { llmProvider.defaultModelName } returns null
        every { llmProviderFactory.getLiveProvider(any()) } returns liveLlmProvider
        every { liveLlmProvider.liveModel } returns testModelLive
        every { agentOrchestrator.status } returns agentStatusFlow
        every { agentOrchestrator.statusOf(any()) } answers { statusByThread[firstArg()] ?: agentStatusFlow }
        observeToolCallsUseCase = mockk()
        every { observeToolCallsUseCase(any()) } returns toolCallsFlow
        every { liveAgentOrchestrator.activeSession } returns activeLiveSessionFlow
        every { checkAudioPermissionUseCase() } returns true
        every { checkVoiceServiceActiveUseCase() } returns true
        every { getChatHistoryUseCase(any()) } returns messagesFlow
        every { observeActivePendingIntentsUseCase() } returns activePendingActionIdsFlow
        every { observeConfirmationsUseCase() } returns flowOf(ConfirmationState())

        coEvery { agentOrchestrator.observeAndProcessMessages(any()) } returns Unit
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        Dispatchers.resetMain()
    }

    private fun geminiConfiguration(key: String) = ProviderConfiguration.Gemini(ProviderProfile.defaultGemini(), Secret(key))

    private fun openAiConfiguration(key: String) =
        ProviderConfiguration.OpenAiCompatible(openAiProfile, "https://api.openai.com/v1", Secret(key))

    private fun modelListing(vararg models: LlmModel): ModelDiscoveryResult =
        ModelDiscoveryResult.Success(models.map { ModelInfo(it.modelName) })

    private fun createViewModel(): AgentDemoViewModel =
        AgentDemoViewModel(
            savedStateHandle,
            getChatHistoryUseCase,
            manageThreadsUseCase,
            sendMessageUseCase,
            agentOrchestrator,
            liveAgentOrchestrator,
            checkAudioPermissionUseCase,
            checkVoiceServiceActiveUseCase,
            profiles,
            llmProviderFactory,
            providerResolver,
            observeActivePendingIntentsUseCase,
            launchPendingIntentUseCase,
            consumePendingIntentUseCase,
            getInstalledAppsUseCase,
            getAppFunctionsUseCase,
            observeConfirmationsUseCase,
            resolveConfirmationUseCase,
            allowToolAlwaysUseCase,
            observeToolCallsUseCase,
        ).also { viewModelStore.put("AgentDemoViewModel", it) }

    @Test
    fun `onEvent OnModelSelected updates thread model when thread exists`() =
        runTest {
            val existingThread =
                ThreadEntity(
                    "thread-1",
                    System.currentTimeMillis(),
                    testModelFlash,
                    null,
                )
            threadsFlow.value = listOf(existingThread)
            coEvery {
                manageThreadsUseCase.rebindThread("thread-1", geminiProfile, testModelPro)
            } returns Unit

            viewModel = createViewModel()

            viewModel.onEvent(AgentUiEvent.OnModelSelected(ModelChoice(geminiProfile, testModelPro)))

            coVerify {
                manageThreadsUseCase.rebindThread("thread-1", geminiProfile, testModelPro)
            }
        }

    private fun userMessage() = MessageEntity("m1", "thread-1", MessageRole.USER, "hello", 1L, MessageProcessingStatus.PROCESSED)

    @Test
    fun `switching a conversation with messages to another destination waits for confirmation`() =
        runTest {
            val thread = ThreadEntity("thread-1", 1L, testModelFlash, null, geminiProfile)
            threadsFlow.value = listOf(thread)
            messagesFlow.value = listOf(userMessage())
            coEvery { manageThreadsUseCase.rebindThread(any(), any(), any()) } returns Unit
            viewModel = createViewModel()
            val gateway = ModelChoice(openAiProfile, openAiModel)

            viewModel.onEvent(AgentUiEvent.OnModelSelected(gateway))

            assertEquals(
                PendingModelSwitch(gateway, "api.openai.com"),
                (viewModel.uiState.value as AgentUiState.Loaded).pendingModelSwitch,
            )
            coVerify(exactly = 0) { manageThreadsUseCase.rebindThread(any(), any(), any()) }

            viewModel.onEvent(AgentUiEvent.OnConfirmModelSwitch)

            coVerify(exactly = 1) { manageThreadsUseCase.rebindThread("thread-1", openAiProfile, openAiModel) }
            assertNull((viewModel.uiState.value as AgentUiState.Loaded).pendingModelSwitch)
        }

    @Test
    fun `starting a new conversation instead leaves the old thread bound to its provider`() =
        runTest {
            threadsFlow.value = listOf(ThreadEntity("thread-1", 1L, testModelFlash, null, geminiProfile))
            messagesFlow.value = listOf(userMessage())
            coEvery { manageThreadsUseCase.rebindThread(any(), any(), any()) } returns Unit
            coEvery { manageThreadsUseCase.createThread(openAiProfile, openAiModel) } returns "thread-2"
            viewModel = createViewModel()

            viewModel.onEvent(AgentUiEvent.OnModelSelected(ModelChoice(openAiProfile, openAiModel)))
            viewModel.onEvent(AgentUiEvent.OnStartNewThreadForModelSwitch)

            coVerify(exactly = 1) { manageThreadsUseCase.createThread(openAiProfile, openAiModel) }
            coVerify(exactly = 0) { manageThreadsUseCase.rebindThread(any(), any(), any()) }
            assertNull((viewModel.uiState.value as AgentUiState.Loaded).pendingModelSwitch)
        }

    @Test
    fun `declining a model switch changes nothing`() =
        runTest {
            threadsFlow.value = listOf(ThreadEntity("thread-1", 1L, testModelFlash, null, geminiProfile))
            messagesFlow.value = listOf(userMessage())
            coEvery { manageThreadsUseCase.rebindThread(any(), any(), any()) } returns Unit
            viewModel = createViewModel()

            viewModel.onEvent(AgentUiEvent.OnModelSelected(ModelChoice(openAiProfile, openAiModel)))
            viewModel.onEvent(AgentUiEvent.OnDismissModelSwitch)

            assertNull((viewModel.uiState.value as AgentUiState.Loaded).pendingModelSwitch)
            coVerify(exactly = 0) { manageThreadsUseCase.rebindThread(any(), any(), any()) }
        }

    @Test
    fun `an empty conversation or the same destination switches without asking`() =
        runTest {
            threadsFlow.value = listOf(ThreadEntity("thread-1", 1L, testModelFlash, null, geminiProfile))
            coEvery { manageThreadsUseCase.rebindThread(any(), any(), any()) } returns Unit
            viewModel = createViewModel()

            viewModel.onEvent(AgentUiEvent.OnModelSelected(ModelChoice(openAiProfile, openAiModel)))
            coVerify(exactly = 1) { manageThreadsUseCase.rebindThread("thread-1", openAiProfile, openAiModel) }

            messagesFlow.value = listOf(userMessage())
            viewModel.onEvent(AgentUiEvent.OnModelSelected(ModelChoice(geminiProfile, testModelPro)))
            coVerify(exactly = 1) { manageThreadsUseCase.rebindThread("thread-1", geminiProfile, testModelPro) }
        }

    @Test
    fun `voice on another provider asks first and creates no thread until confirmed`() =
        runTest {
            selectedProviderFlow.value = LlmProviderName.OPENAI_COMPATIBLE
            every { llmProviderFactory.getLiveProvider(LlmProviderName.OPENAI_COMPATIBLE) } returns null
            every { llmProviderFactory.getLiveProvider(LlmProviderName.GEMINI) } returns liveLlmProvider
            threadsFlow.value = listOf(ThreadEntity("thread-1", 1L, testModelFlash, null))
            coEvery { manageThreadsUseCase.createThread(geminiProfile, testModelLive) } coAnswers {
                threadsFlow.value = listOf(ThreadEntity("thread-live", 3000L, testModelLive, null)) + threadsFlow.value
                "thread-live"
            }
            viewModel = createViewModel()

            viewModel.onEvent(AgentUiEvent.OnStartLiveSession("com.example.chat"))

            assertEquals(
                LiveSetupPrompt.ConfirmVoiceDestination("Google Gemini", "com.example.chat"),
                (viewModel.uiState.value as AgentUiState.Loaded).liveSetupPrompt,
            )
            coVerify(exactly = 0) { manageThreadsUseCase.createThread(any(), any()) }

            viewModel.onEvent(AgentUiEvent.OnDismissLiveSetupPrompt)
            assertNull((viewModel.uiState.value as AgentUiState.Loaded).liveSetupPrompt)
            coVerify(exactly = 0) { manageThreadsUseCase.createThread(any(), any()) }

            viewModel.onEvent(AgentUiEvent.OnStartLiveSession("com.example.chat"))
            viewModel.onEvent(AgentUiEvent.OnConfirmVoiceDestination("com.example.chat"))

            coVerify(exactly = 1) { manageThreadsUseCase.createThread(geminiProfile, testModelLive) }
            assertEquals(
                LiveSetupPrompt.LaunchAssistSession("thread-live", "com.example.chat"),
                (viewModel.uiState.value as AgentUiState.Loaded).liveSetupPrompt,
            )
        }

    @Test
    fun `init creates thread when none exists`() =
        runTest {
            threadsFlow.value = emptyList()
            coEvery { manageThreadsUseCase.createThread(geminiProfile, testModelFlash) } returns "thread-new"

            viewModel = createViewModel()

            coVerify { manageThreadsUseCase.createThread(geminiProfile, testModelFlash) }
        }

    @Test
    fun `init creates thread on the provider default model when none exists`() =
        runTest {
            threadsFlow.value = emptyList()
            every { llmProvider.defaultModelName } returns testModelPro.modelName
            coEvery { manageThreadsUseCase.createThread(geminiProfile, testModelPro) } returns "thread-new"

            viewModel = createViewModel()

            coVerify { manageThreadsUseCase.createThread(geminiProfile, testModelPro) }
        }

    @Test
    fun `init does not create thread when one already exists`() =
        runTest {
            val existingThread =
                ThreadEntity(
                    "thread-1",
                    System.currentTimeMillis(),
                    testModelPro,
                    null,
                )
            threadsFlow.value = listOf(existingThread)
            selectedProviderFlow.value = LlmProviderName.GEMINI

            viewModel = createViewModel()

            coVerify(exactly = 0) { manageThreadsUseCase.createThread(any(), any()) }
            assertEquals(
                existingThread,
                (viewModel.uiState.value as AgentUiState.Loaded).currentThread,
            )
        }

    @Test
    fun `onEvent OnSendMessage calls SendMessageUseCase`() =
        runTest {
            val existingThread =
                ThreadEntity(
                    "thread-1",
                    System.currentTimeMillis(),
                    testModelPro,
                    null,
                )
            threadsFlow.value = listOf(existingThread)
            selectedProviderFlow.value = LlmProviderName.GEMINI

            viewModel = createViewModel()

            coEvery { sendMessageUseCase(any(), any(), any(), any()) } returns "message-id"

            viewModel.onEvent(AgentUiEvent.OnSendMessage("Hello"))

            coVerify {
                sendMessageUseCase(
                    threadId = "thread-1",
                    role = MessageRole.USER,
                    textContent = "Hello",
                    processingStatus = MessageProcessingStatus.PENDING_AGENT_RESPONSE,
                )
            }
        }

    @Test
    fun `state updates when messages are received`() =
        runTest {
            val existingThread =
                ThreadEntity(
                    "thread-1",
                    System.currentTimeMillis(),
                    testModelPro,
                    null,
                )
            threadsFlow.value = listOf(existingThread)
            selectedProviderFlow.value = LlmProviderName.GEMINI

            viewModel = createViewModel()

            val message =
                MessageEntity(
                    "msg-1",
                    "thread-1",
                    MessageRole.USER,
                    "Hello",
                    System.currentTimeMillis(),
                    MessageProcessingStatus.PROCESSED,
                )
            messagesFlow.value = listOf(message)

            assertEquals(listOf(message), (viewModel.uiState.value as AgentUiState.Loaded).messages)
        }

    @Test
    fun `init selects newest thread when multiple exist`() =
        runTest {
            val oldThread =
                ThreadEntity(
                    "thread-old",
                    System.currentTimeMillis() - 1000,
                    testModelPro,
                    null,
                )
            val newThread =
                ThreadEntity(
                    "thread-new",
                    System.currentTimeMillis(),
                    testModelPro,
                    null,
                )
            threadsFlow.value = listOf(newThread, oldThread)
            selectedProviderFlow.value = LlmProviderName.GEMINI

            viewModel = createViewModel()

            assertEquals(newThread, (viewModel.uiState.value as AgentUiState.Loaded).currentThread)
        }

    @Test
    fun `availableModels loads dynamically from provider`() =
        runTest {
            val dynamicModels = listOf(testModelPro)
            coEvery { llmProvider.listModels() } returns modelListing(*dynamicModels.toTypedArray())
            val existingThread =
                ThreadEntity(
                    "thread-1",
                    System.currentTimeMillis(),
                    testModelFlash,
                    null,
                )
            threadsFlow.value = listOf(existingThread)

            viewModel = createViewModel()

            assertEquals(
                dynamicModels,
                (viewModel.uiState.value as AgentUiState.Loaded).availableModels.map { it.model },
            )
        }

    @Test
    fun `init emits Loaded with null currentThread when no threads and no models exist`() =
        runTest {
            threadsFlow.value = emptyList()
            coEvery { llmProvider.listModels() } returns modelListing()

            viewModel = createViewModel()

            val loadedState = viewModel.uiState.value as AgentUiState.Loaded
            assertEquals(null, loadedState.currentThread)
            assertEquals(emptyList<LlmModel>(), loadedState.availableModels)
        }

    @Test
    fun `uiState reflects LiveAgentOrchestrator activeSession on current and other threads`() =
        runTest {
            val thread1 = ThreadEntity("thread-1", 2000L, testModelFlash, null)
            val thread2 = ThreadEntity("thread-2", 1000L, testModelFlash, null)
            threadsFlow.value = listOf(thread1, thread2)

            viewModel = createViewModel()

            activeLiveSessionFlow.value =
                ActiveLiveSession(
                    threadId = "thread-1",
                    status = LiveAgentStatus.Listening,
                )

            val stateOnThread1 = viewModel.uiState.value as AgentUiState.Loaded
            assertEquals(LiveAgentStatus.Listening, stateOnThread1.liveStatus)
            assertFalse(stateOnThread1.isAnotherThreadLiveBusy)

            viewModel.onEvent(AgentUiEvent.OnThreadSelected("thread-2"))

            val stateOnThread2 = viewModel.uiState.value as AgentUiState.Loaded
            assertNull(stateOnThread2.liveStatus)
            assertTrue(stateOnThread2.isAnotherThreadLiveBusy)
        }

    @Test
    fun `OnStartLiveSession checks permission and assistant role before creating Live thread and emitting LaunchAssistSession`() =
        runTest {
            val thread1 = ThreadEntity("thread-1", 2000L, testModelFlash, null)
            threadsFlow.value = listOf(thread1)
            every { checkAudioPermissionUseCase() } returns false
            every { checkVoiceServiceActiveUseCase() } returns false
            coEvery { manageThreadsUseCase.createThread(geminiProfile, testModelLive) } coAnswers {
                val liveThread = ThreadEntity("thread-live", 3000L, testModelLive, null)
                threadsFlow.value = listOf(liveThread) + threadsFlow.value
                "thread-live"
            }

            viewModel = createViewModel()

            viewModel.onEvent(AgentUiEvent.OnStartLiveSession("com.example.chat"))
            assertEquals(
                LiveSetupPrompt.RequestAudioPermission("com.example.chat"),
                (viewModel.uiState.value as AgentUiState.Loaded).liveSetupPrompt,
            )

            every { checkAudioPermissionUseCase() } returns true
            viewModel.onEvent(AgentUiEvent.OnAudioPermissionResult(isGranted = true))
            assertEquals(
                LiveSetupPrompt.SelectDigitalAssistant("com.example.chat"),
                (viewModel.uiState.value as AgentUiState.Loaded).liveSetupPrompt,
            )

            every { checkVoiceServiceActiveUseCase() } returns true
            viewModel.onEvent(AgentUiEvent.OnAssistantSettingsReturned)
            val afterAssistantReady = viewModel.uiState.value as AgentUiState.Loaded
            coVerify(exactly = 1) { manageThreadsUseCase.createThread(geminiProfile, testModelLive) }
            assertEquals("thread-live", afterAssistantReady.currentThread?.threadId)
            assertTrue(afterAssistantReady.isCurrentThreadLive)
            assertEquals(
                LiveSetupPrompt.LaunchAssistSession("thread-live", "com.example.chat"),
                afterAssistantReady.liveSetupPrompt,
            )

            viewModel.onEvent(AgentUiEvent.OnLiveSessionLaunchResult(isLaunched = true))
            val afterLaunched = viewModel.uiState.value as AgentUiState.Loaded
            assertNull(afterLaunched.liveSetupPrompt)
            assertEquals("thread-live", afterLaunched.currentThread?.threadId)
        }

    @Test
    fun `OnAssistantSettingsReturned surfaces AssistantNotSelected when voice service is still inactive`() =
        runTest {
            val thread1 = ThreadEntity("thread-1", 2000L, testModelFlash, null)
            threadsFlow.value = listOf(thread1)
            every { checkAudioPermissionUseCase() } returns true
            every { checkVoiceServiceActiveUseCase() } returns false

            viewModel = createViewModel()

            viewModel.onEvent(AgentUiEvent.OnStartLiveSession("com.example.chat"))
            assertEquals(
                LiveSetupPrompt.SelectDigitalAssistant("com.example.chat"),
                (viewModel.uiState.value as AgentUiState.Loaded).liveSetupPrompt,
            )

            viewModel.onEvent(AgentUiEvent.OnAssistantSettingsReturned)
            val afterReturned = viewModel.uiState.value as AgentUiState.Loaded
            assertEquals(LiveSetupPrompt.AssistantNotSelected, afterReturned.liveSetupPrompt)
            assertEquals("thread-1", afterReturned.currentThread?.threadId)
            coVerify(exactly = 0) { manageThreadsUseCase.createThread(any(), any()) }
        }

    @Test
    fun `OnLiveSessionLaunchResult failure deletes pending Live thread and restores previous thread`() =
        runTest {
            val thread1 = ThreadEntity("thread-1", 2000L, testModelFlash, null)
            threadsFlow.value = listOf(thread1)
            coEvery { manageThreadsUseCase.createThread(geminiProfile, testModelLive) } coAnswers {
                val liveThread = ThreadEntity("thread-live", 3000L, testModelLive, null)
                threadsFlow.value = listOf(liveThread) + threadsFlow.value
                "thread-live"
            }
            coEvery { manageThreadsUseCase.deleteThread("thread-live") } coAnswers {
                threadsFlow.value = threadsFlow.value.filterNot { it.threadId == "thread-live" }
            }

            viewModel = createViewModel()

            viewModel.onEvent(AgentUiEvent.OnStartLiveSession())
            assertEquals(
                "thread-live",
                (viewModel.uiState.value as AgentUiState.Loaded).currentThread?.threadId,
            )

            viewModel.onEvent(AgentUiEvent.OnLiveSessionLaunchResult(isLaunched = false))
            val afterFailure = viewModel.uiState.value as AgentUiState.Loaded
            coVerify(exactly = 1) { manageThreadsUseCase.deleteThread("thread-live") }
            assertEquals("thread-1", afterFailure.currentThread?.threadId)
            assertEquals(LiveSetupPrompt.AssistLaunchFailed, afterFailure.liveSetupPrompt)
        }

    @Test
    fun `Live-model thread ignores OnSendMessage and OnModelSelected creates new text thread`() =
        runTest {
            val liveThread = ThreadEntity("thread-live", 3000L, testModelLive, null)
            threadsFlow.value = listOf(liveThread)
            coEvery { manageThreadsUseCase.createThread(geminiProfile, testModelPro) } coAnswers {
                val newTextThread = ThreadEntity("thread-text", 4000L, testModelPro, null)
                threadsFlow.value = listOf(newTextThread, liveThread)
                "thread-text"
            }

            viewModel = createViewModel()
            assertTrue((viewModel.uiState.value as AgentUiState.Loaded).isCurrentThreadLive)

            viewModel.onEvent(AgentUiEvent.OnSendMessage("Should be ignored"))
            coVerify(exactly = 0) {
                sendMessageUseCase(any(), any(), any(), any(), any(), any(), any())
            }

            viewModel.onEvent(AgentUiEvent.OnModelSelected(ModelChoice(geminiProfile, testModelPro)))
            coVerify(exactly = 0) { manageThreadsUseCase.rebindThread(any(), any(), any()) }
            coVerify(exactly = 1) { manageThreadsUseCase.createThread(geminiProfile, testModelPro) }
            val afterModelSelected = viewModel.uiState.value as AgentUiState.Loaded
            assertEquals("thread-text", afterModelSelected.currentThread?.threadId)
            assertFalse(afterModelSelected.isCurrentThreadLive)
        }

    @Test
    fun `Live setup failure events surface error prompts and dismiss clears prompt`() =
        runTest {
            val thread1 = ThreadEntity("thread-1", 2000L, testModelFlash, null)
            threadsFlow.value = listOf(thread1)
            viewModel = createViewModel()

            viewModel.onEvent(AgentUiEvent.OnAudioPermissionResult(isGranted = false))
            assertEquals(
                LiveSetupPrompt.AudioPermissionDenied,
                (viewModel.uiState.value as AgentUiState.Loaded).liveSetupPrompt,
            )

            viewModel.onEvent(AgentUiEvent.OnAssistantSettingsUnavailable)
            assertEquals(
                LiveSetupPrompt.AssistantSettingsUnavailable,
                (viewModel.uiState.value as AgentUiState.Loaded).liveSetupPrompt,
            )

            viewModel.onEvent(AgentUiEvent.OnLiveSessionLaunchResult(isLaunched = false))
            assertEquals(
                LiveSetupPrompt.AssistLaunchFailed,
                (viewModel.uiState.value as AgentUiState.Loaded).liveSetupPrompt,
            )

            viewModel.onEvent(AgentUiEvent.OnDismissLiveSetupPrompt)
            assertNull((viewModel.uiState.value as AgentUiState.Loaded).liveSetupPrompt)
        }

    @Test
    fun `newThreadModel is the provider default model when current thread model is not offered`() =
        runTest {
            every { llmProvider.defaultModelName } returns testModelPro.modelName
            val ttsModel = LlmModel(LlmProviderName.GEMINI, "gemini-2.5-flash-preview-tts")
            val existingThread =
                ThreadEntity(
                    "thread-1",
                    System.currentTimeMillis(),
                    ttsModel,
                    null,
                )
            threadsFlow.value = listOf(existingThread)

            viewModel = createViewModel()

            val loadedState = viewModel.uiState.value as AgentUiState.Loaded
            assertEquals(existingThread, loadedState.currentThread)
            assertEquals(ModelChoice(geminiProfile, testModelPro), loadedState.defaultModel)
            assertEquals(ModelChoice(geminiProfile, testModelPro), loadedState.newThreadModel)
        }

    private val openAiModel = LlmModel(LlmProviderName.OPENAI_COMPATIBLE, "gpt-4o")

    private fun openAiProviderListing(vararg models: LlmModel): LlmProvider {
        val provider = mockk<LlmProvider>()
        coEvery { provider.listModels() } returns modelListing(*models)
        every { provider.defaultModelName } returns null
        every { llmProviderFactory.create(match { it is ProviderConfiguration.OpenAiCompatible }) } returns provider
        return provider
    }

    @Test
    fun `availableModels list the active profile's models and only the configured model of the others`() =
        runTest {
            val openAi = openAiProviderListing(openAiModel)
            val configured =
                ProviderConfiguration.OpenAiCompatible(
                    openAiProfile.copy(modelId = openAiModel.modelName),
                    "https://api.openai.com/v1",
                    Secret("sk"),
                )
            configurationsFlow.value = listOf(geminiConfiguration("key"), configured)
            threadsFlow.value = listOf(ThreadEntity("thread-1", 1L, testModelFlash, null))

            viewModel = createViewModel()

            assertEquals(
                listOf(testModelFlash, testModelPro, openAiModel),
                (viewModel.uiState.value as AgentUiState.Loaded).availableModels.map { it.model },
            )
            coVerify(exactly = 0) { openAi.listModels() }
        }

    @Test
    fun `a provider that is not configured contributes no models`() =
        runTest {
            configurationsFlow.value = listOf(geminiConfiguration("key"))
            openAiProviderListing(openAiModel)
            threadsFlow.value = listOf(ThreadEntity("thread-1", 1L, testModelFlash, null))

            viewModel = createViewModel()

            assertEquals(
                listOf(testModelFlash, testModelPro),
                (viewModel.uiState.value as AgentUiState.Loaded).availableModels.map { it.model },
            )
        }

    @Test
    fun `when the active profile is the OpenAI one its model becomes the default for new threads`() =
        runTest {
            selectedProviderFlow.value = LlmProviderName.OPENAI_COMPATIBLE
            openAiProviderListing(openAiModel)
            configurationsFlow.value = listOf(openAiConfiguration("sk"))
            threadsFlow.value = emptyList()
            coEvery { manageThreadsUseCase.createThread(any(), any()) } returns "new-thread"

            viewModel = createViewModel()

            coVerify { manageThreadsUseCase.createThread(openAiProfile, openAiModel) }
        }

    @Test
    fun `a new thread never defaults to another profile when the active one is not usable`() =
        runTest {
            val openAi = openAiProviderListing(openAiModel)
            val gateway =
                ProviderConfiguration.OpenAiCompatible(
                    openAiProfile.copy(modelId = openAiModel.modelName),
                    "https://api.openai.com/v1",
                    Secret("sk"),
                )
            // Gemini is active but has no usable configuration, so only the other profile is ready.
            configurationsFlow.value = listOf(gateway)
            threadsFlow.value = emptyList()

            viewModel = createViewModel()

            assertNull((viewModel.uiState.value as AgentUiState.Loaded).defaultModel)
            coVerify(exactly = 0) { manageThreadsUseCase.createThread(any(), any()) }
            coVerify(exactly = 0) { openAi.listModels() }
        }

    @Test
    fun `a gateway that lists no models never hands new threads to Gemini`() =
        runTest {
            selectedProviderFlow.value = LlmProviderName.OPENAI_COMPATIBLE
            val gateway = openAiProviderListing()
            configurationsFlow.value = listOf(geminiConfiguration("key"), openAiConfiguration("sk"))
            threadsFlow.value = emptyList()

            viewModel = createViewModel()

            assertNull((viewModel.uiState.value as AgentUiState.Loaded).defaultModel)
            coVerify(exactly = 0) { manageThreadsUseCase.createThread(any(), any()) }
            coVerify(exactly = 1) { gateway.listModels() }
        }

    @Test
    fun `a failed model listing leaves that provider without models instead of failing`() =
        runTest {
            coEvery { llmProvider.listModels() } returns
                ModelDiscoveryResult.Failure(LlmError.Authentication("bad key"))
            threadsFlow.value = listOf(ThreadEntity("thread-1", 1L, testModelFlash, null))

            viewModel = createViewModel()

            assertEquals(emptyList<LlmModel>(), (viewModel.uiState.value as AgentUiState.Loaded).availableModels)
        }

    private val workProfile = geminiProfile.copy(id = "work", displayName = "Work Gemini")

    @Test
    fun `the same model offered by two profiles stays two separate choices`() =
        runTest {
            val work = workProfile.copy(modelId = testModelFlash.modelName)
            configurationsFlow.value = listOf(geminiConfiguration("key"), ProviderConfiguration.Gemini(work, Secret("work-key")))
            threadsFlow.value = listOf(ThreadEntity("thread-1", 1L, testModelFlash, null, geminiProfile))

            viewModel = createViewModel()

            val choices = (viewModel.uiState.value as AgentUiState.Loaded).availableModels
            assertEquals(listOf(geminiProfile, geminiProfile, work), choices.map { it.profile })
            assertEquals(listOf(testModelFlash, testModelPro, testModelFlash), choices.map { it.model })
        }

    @Test
    fun `picking a model of another profile rebinds the thread to that profile`() =
        runTest {
            configurationsFlow.value = listOf(geminiConfiguration("key"), ProviderConfiguration.Gemini(workProfile, Secret("work-key")))
            threadsFlow.value = listOf(ThreadEntity("thread-1", 1L, testModelFlash, null, geminiProfile))
            savedStateHandle[MainActivity.ARG_THREAD_ID] = "thread-1"
            coEvery { manageThreadsUseCase.rebindThread(any(), any(), any()) } returns Unit
            viewModel = createViewModel()

            viewModel.onEvent(AgentUiEvent.OnModelSelected(ModelChoice(workProfile, testModelPro)))

            coVerify(exactly = 1) { manageThreadsUseCase.rebindThread("thread-1", workProfile, testModelPro) }
        }

    @Test
    fun `new threads default to the active profile's model`() =
        runTest {
            openAiProviderListing(openAiModel)
            configurationsFlow.value = listOf(geminiConfiguration("key"), openAiConfiguration("sk"))
            selectedProviderFlow.value = LlmProviderName.OPENAI_COMPATIBLE
            threadsFlow.value = emptyList()
            coEvery { manageThreadsUseCase.createThread(any(), any()) } returns "new-thread"

            viewModel = createViewModel()

            coVerify { manageThreadsUseCase.createThread(openAiProfile, openAiModel) }
            assertEquals(ModelChoice(openAiProfile, openAiModel), (viewModel.uiState.value as AgentUiState.Loaded).defaultModel)
        }

    @Test
    fun `a new Live thread is bound to a Gemini profile that is ready to use`() =
        runTest {
            coEvery { providerResolver.readyProfileFor(LlmProviderName.GEMINI) } returns workProfile
            threadsFlow.value = listOf(ThreadEntity("thread-1", 1L, testModelFlash, null, geminiProfile))
            coEvery { manageThreadsUseCase.createThread(workProfile, testModelLive) } returns "thread-live"
            viewModel = createViewModel()

            viewModel.onEvent(AgentUiEvent.OnStartLiveSession())

            coVerify(exactly = 1) { manageThreadsUseCase.createThread(workProfile, testModelLive) }
        }

    @Test
    fun `a thread on a provider without live voice is not a live thread`() =
        runTest {
            every { llmProviderFactory.getLiveProvider(LlmProviderName.OPENAI_COMPATIBLE) } returns null
            threadsFlow.value = listOf(ThreadEntity("thread-1", 1L, openAiModel, null))
            savedStateHandle[MainActivity.ARG_THREAD_ID] = "thread-1"

            viewModel = createViewModel()

            val state = viewModel.uiState.value as AgentUiState.Loaded
            assertEquals(false, state.isCurrentThreadLive)
            assertEquals(openAiModel, state.currentThread?.llmModel)
        }

    private fun thread(id: String) = ThreadEntity(id, System.currentTimeMillis(), testModelFlash, null)

    private fun record(
        id: String,
        at: Long,
        state: ToolCallState = ToolCallState.SUCCEEDED,
    ) = ToolCallRecord(id, "chat_send", "AppFunctions#send", "com.example.chat", "{}", state, "ok", null, 120, 0, at)

    @Test
    fun `the status shown is the status of the current thread only`() =
        runTest {
            val busy = MutableStateFlow<AgentStatus>(AgentStatus.Thinking)
            statusByThread["thread-2"] = busy
            threadsFlow.value = listOf(thread("thread-1"), thread("thread-2"))
            savedStateHandle[MainActivity.ARG_THREAD_ID] = "thread-1"
            viewModel = createViewModel()

            assertEquals(AgentStatus.Idle, (viewModel.uiState.value as AgentUiState.Loaded).status)

            savedStateHandle[MainActivity.ARG_THREAD_ID] = "thread-2"
            assertEquals(AgentStatus.Thinking, (viewModel.uiState.value as AgentUiState.Loaded).status)

            busy.value = AgentStatus.Idle
            assertEquals(AgentStatus.Idle, (viewModel.uiState.value as AgentUiState.Loaded).status)
        }

    @Test
    fun `tool calls are shown among the messages in the order they happened`() =
        runTest {
            threadsFlow.value = listOf(thread("thread-1"))
            savedStateHandle[MainActivity.ARG_THREAD_ID] = "thread-1"
            viewModel = createViewModel()

            fun message(
                id: String,
                at: Long,
                role: MessageRole,
            ) = MessageEntity(id, "thread-1", role, id, at, MessageProcessingStatus.PROCESSED)

            messagesFlow.value = listOf(message("question", 1, MessageRole.USER), message("answer", 30, MessageRole.ASSISTANT))
            toolCallsFlow.value = listOf(record("c1", 10), record("c2", 20))

            val timeline = (viewModel.uiState.value as AgentUiState.Loaded).timeline
            assertEquals(listOf("m:question", "t:c1", "t:c2", "m:answer"), timeline.map { it.key })
        }

    @Test
    fun `a tool call that gets its result updates the card in place`() =
        runTest {
            threadsFlow.value = listOf(thread("thread-1"))
            savedStateHandle[MainActivity.ARG_THREAD_ID] = "thread-1"
            viewModel = createViewModel()

            toolCallsFlow.value = listOf(record("c1", 10, ToolCallState.PENDING))
            val pending = (viewModel.uiState.value as AgentUiState.Loaded).timeline.single() as ChatItemUi.ToolCall
            assertEquals(ToolCallState.PENDING, pending.record.state)

            toolCallsFlow.value = listOf(record("c1", 10, ToolCallState.SUCCEEDED))
            val done = (viewModel.uiState.value as AgentUiState.Loaded).timeline.single() as ChatItemUi.ToolCall
            assertEquals(ToolCallState.SUCCEEDED, done.record.state)
        }

    @Test
    fun `OnAllowAlwaysConfirmation asks the use case to approve the call and remember the function`() =
        runTest {
            configurationsFlow.value = listOf(geminiConfiguration("key"))
            threadsFlow.value = listOf(ThreadEntity("thread-1", 1L, testModelFlash, null, geminiProfile))
            savedStateHandle[MainActivity.ARG_THREAD_ID] = "thread-1"
            viewModel = createViewModel()

            viewModel.onEvent(AgentUiEvent.OnAllowAlwaysConfirmation("confirmation-1"))

            coVerify(exactly = 1) { allowToolAlwaysUseCase("confirmation-1") }
        }
}
