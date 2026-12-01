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
package com.example.appfunctions.agent.ui.voice

import com.example.appfunctions.agent.data.ConfirmationRepository
import com.example.appfunctions.agent.data.LlmModel
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.ActiveLiveSession
import com.example.appfunctions.agent.domain.LiveAgentOrchestrator
import com.example.appfunctions.agent.domain.LiveAgentStatus
import com.example.appfunctions.agent.domain.LiveLlmProvider
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.domain.appfunction.AppInfo
import com.example.appfunctions.agent.domain.appfunction.GetInstalledAppsUseCase
import com.example.appfunctions.agent.domain.chat.ManageThreadsUseCase
import com.example.appfunctions.agent.domain.execution.AllowToolAlwaysUseCase
import com.example.appfunctions.agent.domain.execution.ConfirmationDecision
import com.example.appfunctions.agent.domain.execution.ConfirmationReason
import com.example.appfunctions.agent.domain.execution.ConfirmationRequest
import com.example.appfunctions.agent.domain.execution.ObserveConfirmationsUseCase
import com.example.appfunctions.agent.domain.execution.ResolveConfirmationUseCase
import com.example.appfunctions.agent.domain.execution.ShownArgument
import com.example.appfunctions.agent.domain.live.CheckAudioPermissionUseCase
import com.example.appfunctions.agent.domain.tools.ClassificationSource
import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.llm.configuration.BuiltInGeminiKey
import com.example.appfunctions.agent.llm.configuration.DefaultProviderResolver
import com.example.appfunctions.agent.llm.configuration.FakeCredentialRepository
import com.example.appfunctions.agent.llm.configuration.FakeProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.ui.screens.agentdemo.FakeSettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalCoroutinesApi::class)
class LiveVoiceOverlayStateHolderTest {
    private lateinit var liveAgentOrchestrator: LiveAgentOrchestrator
    private lateinit var manageThreadsUseCase: ManageThreadsUseCase
    private lateinit var profiles: FakeProviderProfileRepository
    private lateinit var llmProviderFactory: LlmProviderFactory
    private lateinit var liveLlmProvider: LiveLlmProvider
    private lateinit var checkAudioPermissionUseCase: CheckAudioPermissionUseCase
    private lateinit var getInstalledAppsUseCase: GetInstalledAppsUseCase

    private val activeSessionFlow = MutableStateFlow<ActiveLiveSession?>(null)
    private val testLiveModel = LlmModel(LlmProviderName.GEMINI, "gemini-3.8-live")
    private val chatAppInfo = AppInfo("com.example.chat", "ChatApp", null)

    @Before
    fun setUp() {
        liveAgentOrchestrator = mockk(relaxed = true)
        manageThreadsUseCase = mockk(relaxed = true)
        profiles = FakeProviderProfileRepository()
        liveLlmProvider = mockk()
        llmProviderFactory = mockk(relaxed = true)
        checkAudioPermissionUseCase = mockk()
        getInstalledAppsUseCase = mockk()

        every { liveAgentOrchestrator.activeSession } returns activeSessionFlow
        every { llmProviderFactory.getLiveProvider(any()) } returns liveLlmProvider
        every { liveLlmProvider.liveModel } returns testLiveModel
        every { checkAudioPermissionUseCase() } returns true
        every { getInstalledAppsUseCase() } returns listOf(chatAppInfo)
    }

    @Test
    fun `OnSessionShown runs session, maps InvokingTool AppInfo, and hides on Ended`() =
        runTest {
            val statusChannel = Channel<LiveAgentStatus>(Channel.UNLIMITED)
            stubRunSession("thread-1", "com.example.chat", statusChannel.consumeAsFlow())

            val holder = createStateHolder()
            advanceUntilIdle()

            holder.onEvent(
                LiveOverlayUiEvent.OnSessionShown(
                    threadId = "thread-1",
                    targetPackageName = "com.example.chat",
                ),
            )
            statusChannel.send(LiveAgentStatus.InvokingTool("sendMessage", "com.example.chat"))
            advanceUntilIdle()

            assertTrue(holder.uiState.value.isVisible)
            assertEquals("thread-1", holder.uiState.value.threadId)
            assertEquals(
                LiveOverlayStatus.InvokingTool("sendMessage", "com.example.chat"),
                holder.uiState.value.status,
            )
            assertEquals(chatAppInfo, holder.uiState.value.invokingApp)
            assertTrue(holder.uiState.value.keepVisibleOnSystemDialogsClose)

            statusChannel.send(LiveAgentStatus.Ended)
            statusChannel.close()
            advanceUntilIdle()

            assertFalse(holder.uiState.value.isVisible)
            assertNull(holder.uiState.value.status)
            assertFalse(holder.uiState.value.keepVisibleOnSystemDialogsClose)
            holder.close()
        }

    private fun confirmationRequest(threadId: String) =
        ConfirmationRequest(
            threadId = threadId,
            callId = "call-1",
            ref = ToolRef("com.example.chat", "com.example.chat.Fns#sendMessage"),
            risk = RiskCategory.SENSITIVE,
            source = ClassificationSource.BUNDLED,
            note = null,
            arguments = listOf(ShownArgument("to", "Alice")),
            reason = ConfirmationReason.POLICY,
            timeoutMillis = 60_000,
        )

    @Test
    fun `a pending confirmation of the session thread is offered and one of another thread is not`() =
        runTest {
            val statusChannel = Channel<LiveAgentStatus>(Channel.UNLIMITED)
            stubRunSession("thread-1", "com.example.chat", statusChannel.consumeAsFlow())
            val holder = createStateHolder()
            advanceUntilIdle()
            holder.onEvent(LiveOverlayUiEvent.OnSessionShown(threadId = "thread-1", targetPackageName = "com.example.chat"))
            statusChannel.send(LiveAgentStatus.AwaitingConfirmation("sendMessage", "com.example.chat"))
            val other = async { confirmations.await("other", confirmationRequest("thread-2")) }
            val own = async { confirmations.await("own", confirmationRequest("thread-1")) }
            advanceUntilIdle()

            assertEquals(LiveOverlayStatus.AwaitingConfirmation("sendMessage", "com.example.chat"), holder.uiState.value.status)
            assertEquals("own", holder.uiState.value.confirmation?.confirmationId)
            assertTrue(holder.uiState.value.keepVisibleOnSystemDialogsClose)

            confirmations.resolve("other", ConfirmationDecision.DENIED)
            confirmations.resolve("own", ConfirmationDecision.DENIED)
            other.await()
            own.await()
            statusChannel.close()
            holder.close()
        }

    @Test
    fun `a tap answers the pending confirmation and nothing else does`() =
        runTest {
            val statusChannel = Channel<LiveAgentStatus>(Channel.UNLIMITED)
            stubRunSession("thread-1", "com.example.chat", statusChannel.consumeAsFlow())
            val holder = createStateHolder()
            advanceUntilIdle()
            holder.onEvent(LiveOverlayUiEvent.OnSessionShown(threadId = "thread-1", targetPackageName = "com.example.chat"))
            val answer = async { confirmations.await("own", confirmationRequest("thread-1")) }
            val foreign = async { confirmations.await("foreign", confirmationRequest("thread-2")) }
            advanceUntilIdle()

            holder.onEvent(LiveOverlayUiEvent.OnAnswerConfirmation("foreign", ConfirmationDecision.CONFIRMED))
            advanceUntilIdle()
            assertTrue(foreign.isActive)

            holder.onEvent(LiveOverlayUiEvent.OnAnswerConfirmation("own", ConfirmationDecision.CONFIRMED))
            advanceUntilIdle()

            assertEquals(ConfirmationDecision.CONFIRMED, answer.await())
            confirmations.resolve("foreign", ConfirmationDecision.DENIED)
            foreign.await()
            statusChannel.close()
            holder.close()
        }

    @Test
    fun `OnSessionShown without threadId creates Live-model thread and avoids duplicate restart`() =
        runTest {
            coEvery { manageThreadsUseCase.createThread(ProviderProfile.defaultGemini(), testLiveModel) } returns "thread-live"
            val statusChannel = Channel<LiveAgentStatus>(Channel.UNLIMITED)
            stubRunSession("thread-live", null, statusChannel.consumeAsFlow())

            val holder = createStateHolder()

            holder.onEvent(LiveOverlayUiEvent.OnSessionShown())
            statusChannel.send(LiveAgentStatus.Listening)
            advanceUntilIdle()

            coVerify(exactly = 1) { manageThreadsUseCase.createThread(ProviderProfile.defaultGemini(), testLiveModel) }
            assertTrue(holder.uiState.value.isVisible)
            assertEquals("thread-live", holder.uiState.value.threadId)
            assertEquals(LiveOverlayStatus.Listening, holder.uiState.value.status)

            // Re-showing without explicit args while active keeps the current session running.
            holder.onEvent(LiveOverlayUiEvent.OnSessionShown())
            advanceUntilIdle()
            coVerify(exactly = 1) { manageThreadsUseCase.createThread(ProviderProfile.defaultGemini(), testLiveModel) }
            verify(exactly = 1) { liveAgentOrchestrator.runSession("thread-live", null) }

            holder.onEvent(LiveOverlayUiEvent.OnSessionHidden)
            advanceUntilIdle()
            assertFalse(holder.uiState.value.isVisible)
            assertNull(holder.uiState.value.status)
            holder.close()
        }

    @Test
    fun `OnSessionShown never sends voice to another provider than the one in use`() =
        runTest {
            val gateway =
                ProviderProfile(
                    id = "gw",
                    displayName = "Gateway",
                    providerType = LlmProviderName.OPENAI_COMPATIBLE,
                    baseUrl = "https://gw.example/v1",
                )
            profiles.upsert(gateway)
            profiles.setActive("gw")
            every { llmProviderFactory.getLiveProvider(LlmProviderName.OPENAI_COMPATIBLE) } returns null
            every { llmProviderFactory.getLiveProvider(LlmProviderName.GEMINI) } returns liveLlmProvider

            val holder = createStateHolder()
            holder.onEvent(LiveOverlayUiEvent.OnSessionShown())
            advanceUntilIdle()

            coVerify(exactly = 0) { manageThreadsUseCase.createThread(any(), any()) }
            verify(exactly = 0) { liveAgentOrchestrator.runSession(any(), any()) }
            assertEquals(LiveOverlayStatus.Error.VoiceDestinationUnconfirmed("Google Gemini"), holder.uiState.value.status)
            holder.close()
        }

    @Test
    fun `OnRetryClicked reuses Live-model thread created for failed session`() =
        runTest {
            coEvery { manageThreadsUseCase.createThread(ProviderProfile.defaultGemini(), testLiveModel) } returns "thread-live"
            var calls = 0
            every { liveAgentOrchestrator.runSession("thread-live", null) } answers {
                calls++
                if (calls == 1) {
                    flow {
                        activeSessionFlow.value =
                            ActiveLiveSession("thread-live", LiveAgentStatus.Error("Disconnected"))
                        emit(LiveAgentStatus.Error("Disconnected"))
                        activeSessionFlow.value = null
                        awaitCancellation()
                    }
                } else {
                    flow {
                        activeSessionFlow.value =
                            ActiveLiveSession("thread-live", LiveAgentStatus.Listening)
                        emit(LiveAgentStatus.Listening)
                        awaitCancellation()
                    }
                }
            }

            val holder = createStateHolder()

            holder.onEvent(LiveOverlayUiEvent.OnSessionShown())
            advanceUntilIdle()

            assertEquals("thread-live", holder.uiState.value.threadId)
            assertEquals(
                LiveOverlayStatus.Error.SessionFailed("Disconnected"),
                holder.uiState.value.status,
            )

            holder.onEvent(LiveOverlayUiEvent.OnRetryClicked)
            advanceUntilIdle()

            coVerify(exactly = 1) { manageThreadsUseCase.createThread(ProviderProfile.defaultGemini(), testLiveModel) }
            assertEquals(2, calls)
            assertEquals(LiveOverlayStatus.Listening, holder.uiState.value.status)
            holder.close()
        }

    @Test
    fun `OnSessionShown surfaces AudioPermissionRequired when microphone permission is missing`() =
        runTest {
            every { checkAudioPermissionUseCase() } returns false

            val holder = createStateHolder()

            holder.onEvent(LiveOverlayUiEvent.OnSessionShown(threadId = "thread-1"))
            advanceUntilIdle()

            assertTrue(holder.uiState.value.isVisible)
            assertEquals(
                LiveOverlayStatus.Error.AudioPermissionRequired,
                holder.uiState.value.status,
            )
            verify(exactly = 0) { liveAgentOrchestrator.runSession(any(), any()) }
            holder.close()
        }

    @Test
    fun `Error state stays visible and OnRetryClicked awaits cleanup before restarting`() =
        runTest {
            val firstCleanedUp = AtomicBoolean(false)
            var secondSawCleanup = false
            var calls = 0

            every { liveAgentOrchestrator.runSession("thread-1", "com.example.chat") } answers {
                calls++
                if (calls == 1) {
                    flow {
                        activeSessionFlow.value =
                            ActiveLiveSession("thread-1", LiveAgentStatus.Error("Disconnected"))
                        emit(LiveAgentStatus.Error("Disconnected"))
                        activeSessionFlow.value = null
                        try {
                            awaitCancellation()
                        } finally {
                            firstCleanedUp.set(true)
                        }
                    }
                } else {
                    secondSawCleanup = firstCleanedUp.get()
                    flow {
                        activeSessionFlow.value =
                            ActiveLiveSession("thread-1", LiveAgentStatus.Listening)
                        emit(LiveAgentStatus.Listening)
                        awaitCancellation()
                    }
                }
            }

            val holder = createStateHolder()

            holder.onEvent(
                LiveOverlayUiEvent.OnSessionShown(
                    threadId = "thread-1",
                    targetPackageName = "com.example.chat",
                ),
            )
            advanceUntilIdle()

            assertTrue(holder.uiState.value.isVisible)
            assertEquals(
                LiveOverlayStatus.Error.SessionFailed("Disconnected"),
                holder.uiState.value.status,
            )

            holder.onEvent(LiveOverlayUiEvent.OnRetryClicked)
            advanceUntilIdle()

            assertEquals(2, calls)
            assertTrue(firstCleanedUp.get())
            assertTrue(secondSawCleanup)
            assertEquals(LiveOverlayStatus.Listening, holder.uiState.value.status)

            holder.onEvent(LiveOverlayUiEvent.OnStopClicked)
            advanceUntilIdle()
            assertFalse(holder.uiState.value.isVisible)
            holder.close()
        }

    private fun stubRunSession(
        threadId: String,
        targetPackageName: String?,
        upstream: Flow<LiveAgentStatus>,
    ) {
        every { liveAgentOrchestrator.runSession(threadId, targetPackageName) } returns
            upstream
                .onEach { status ->
                    activeSessionFlow.value =
                        if (status is LiveAgentStatus.Ended) {
                            null
                        } else {
                            ActiveLiveSession(threadId = threadId, status = status)
                        }
                }
                .onCompletion { activeSessionFlow.value = null }
    }

    @Test
    fun `always allow approves and remembers the pending confirmation and ignores another thread's`() =
        runTest {
            val statusChannel = Channel<LiveAgentStatus>(Channel.UNLIMITED)
            stubRunSession("thread-1", "com.example.chat", statusChannel.consumeAsFlow())
            val holder = createStateHolder()
            advanceUntilIdle()
            holder.onEvent(LiveOverlayUiEvent.OnSessionShown(threadId = "thread-1", targetPackageName = "com.example.chat"))
            val answer = async { confirmations.await("own", confirmationRequest("thread-1")) }
            val foreign = async { confirmations.await("foreign", confirmationRequest("thread-2")) }
            advanceUntilIdle()

            holder.onEvent(LiveOverlayUiEvent.OnAllowAlwaysConfirmation("foreign"))
            advanceUntilIdle()
            assertTrue(foreign.isActive)
            assertEquals(emptySet<ToolRef>(), settings.toolPolicies.first().alwaysAllowed)

            holder.onEvent(LiveOverlayUiEvent.OnAllowAlwaysConfirmation("own"))
            advanceUntilIdle()

            assertEquals(ConfirmationDecision.CONFIRMED, answer.await())
            assertEquals(setOf(confirmationRequest("thread-1").ref), settings.toolPolicies.first().alwaysAllowed)
            confirmations.resolve("foreign", ConfirmationDecision.DENIED)
            foreign.await()
            statusChannel.close()
            holder.close()
        }

    private val confirmations = ConfirmationRepository()
    private val settings = FakeSettingsRepository()

    private fun TestScope.createStateHolder(): LiveVoiceOverlayStateHolder {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return LiveVoiceOverlayStateHolder(
            liveAgentOrchestrator = liveAgentOrchestrator,
            manageThreadsUseCase = manageThreadsUseCase,
            profiles = profiles,
            providerResolver = DefaultProviderResolver(profiles, FakeCredentialRepository(), BuiltInGeminiKey(null)),
            llmProviderFactory = llmProviderFactory,
            checkAudioPermissionUseCase = checkAudioPermissionUseCase,
            getInstalledAppsUseCase = getInstalledAppsUseCase,
            observeConfirmationsUseCase = ObserveConfirmationsUseCase(confirmations),
            resolveConfirmationUseCase = ResolveConfirmationUseCase(confirmations),
            allowToolAlwaysUseCase = AllowToolAlwaysUseCase(confirmations, settings),
            mainDispatcher = dispatcher,
            ioDispatcher = dispatcher,
        )
    }
}
