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

import android.annotation.SuppressLint
import androidx.annotation.VisibleForTesting
import com.example.appfunctions.agent.domain.LiveAgentOrchestrator
import com.example.appfunctions.agent.domain.LiveAgentStatus
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.domain.appfunction.AppInfo
import com.example.appfunctions.agent.domain.appfunction.GetInstalledAppsUseCase
import com.example.appfunctions.agent.domain.chat.ManageThreadsUseCase
import com.example.appfunctions.agent.domain.execution.AllowToolAlwaysUseCase
import com.example.appfunctions.agent.domain.execution.ObserveConfirmationsUseCase
import com.example.appfunctions.agent.domain.execution.ResolveConfirmationUseCase
import com.example.appfunctions.agent.domain.live.CheckAudioPermissionUseCase
import com.example.appfunctions.agent.domain.liveRouteFor
import com.example.appfunctions.agent.llm.configuration.ProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.ProviderResolver
import com.example.appfunctions.agent.llm.configuration.activeProviderType
import com.example.appfunctions.agent.llm.configuration.destinationLabel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Session-scoped state holder for the floating Live voice session overlay.
 *
 * Owns the [Job] collecting [LiveAgentOrchestrator.runSession] from `onShow` to `onHide`, observes
 * [LiveAgentOrchestrator.activeSession] as the single source of truth for active session status,
 * and exposes a single read-only [uiState] flow and [onEvent] entry point.
 */
class LiveVoiceOverlayStateHolder
    @VisibleForTesting
    internal constructor(
        private val liveAgentOrchestrator: LiveAgentOrchestrator,
        private val manageThreadsUseCase: ManageThreadsUseCase,
        private val profiles: ProviderProfileRepository,
        private val providerResolver: ProviderResolver,
        private val llmProviderFactory: LlmProviderFactory,
        private val checkAudioPermissionUseCase: CheckAudioPermissionUseCase,
        private val getInstalledAppsUseCase: GetInstalledAppsUseCase,
        private val observeConfirmationsUseCase: ObserveConfirmationsUseCase,
        private val resolveConfirmationUseCase: ResolveConfirmationUseCase,
        private val allowToolAlwaysUseCase: AllowToolAlwaysUseCase,
        mainDispatcher: CoroutineDispatcher,
        ioDispatcher: CoroutineDispatcher,
    ) : AutoCloseable {
        @Inject
        constructor(
            liveAgentOrchestrator: LiveAgentOrchestrator,
            manageThreadsUseCase: ManageThreadsUseCase,
            profiles: ProviderProfileRepository,
            providerResolver: ProviderResolver,
            llmProviderFactory: LlmProviderFactory,
            checkAudioPermissionUseCase: CheckAudioPermissionUseCase,
            getInstalledAppsUseCase: GetInstalledAppsUseCase,
            observeConfirmationsUseCase: ObserveConfirmationsUseCase,
            resolveConfirmationUseCase: ResolveConfirmationUseCase,
            allowToolAlwaysUseCase: AllowToolAlwaysUseCase,
        ) : this(
            liveAgentOrchestrator = liveAgentOrchestrator,
            manageThreadsUseCase = manageThreadsUseCase,
            profiles = profiles,
            providerResolver = providerResolver,
            llmProviderFactory = llmProviderFactory,
            checkAudioPermissionUseCase = checkAudioPermissionUseCase,
            getInstalledAppsUseCase = getInstalledAppsUseCase,
            observeConfirmationsUseCase = observeConfirmationsUseCase,
            resolveConfirmationUseCase = resolveConfirmationUseCase,
            allowToolAlwaysUseCase = allowToolAlwaysUseCase,
            mainDispatcher = Dispatchers.Main.immediate,
            ioDispatcher = Dispatchers.IO,
        )

        private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        private val isVisible = MutableStateFlow(false)
        private val localSessionState =
            MutableStateFlow<LocalOverlaySessionState>(LocalOverlaySessionState.Idle)
        private val installedApps = MutableStateFlow<List<AppInfo>>(emptyList())
        private var sessionJob: Job? = null

        /** Read-only UI state observed by `AgentVoiceInteractionSession` and [LiveVoiceSessionOverlay]. */
        val uiState: StateFlow<LiveOverlayUiState> =
            combine(
                isVisible,
                localSessionState,
                liveAgentOrchestrator.activeSession,
                installedApps,
                observeConfirmationsUseCase(),
            ) { visible, localState, activeSession, apps, confirmations ->
                val resolvedThreadId: String?
                val status: LiveOverlayStatus?
                when (localState) {
                    LocalOverlaySessionState.Idle -> {
                        resolvedThreadId = activeSession?.threadId
                        status = activeSession?.status?.toOverlayStatus()
                    }
                    is LocalOverlaySessionState.Preparing -> {
                        resolvedThreadId = localState.threadId
                        status = LiveOverlayStatus.Connecting
                    }
                    is LocalOverlaySessionState.Running -> {
                        resolvedThreadId = activeSession?.threadId ?: localState.threadId
                        status =
                            activeSession?.status?.toOverlayStatus()
                                ?: LiveOverlayStatus.Connecting
                    }
                    is LocalOverlaySessionState.Failed -> {
                        resolvedThreadId = localState.threadId
                        status = localState.error
                    }
                }

                val invokingApp =
                    (status as? LiveOverlayStatus.InvokingTool)
                        ?.packageName
                        ?.takeIf { it.isNotBlank() }
                        ?.let { pkg -> apps.find { it.packageName == pkg } }

                val isActiveConversation =
                    status is LiveOverlayStatus.Connecting ||
                        status is LiveOverlayStatus.Listening ||
                        status is LiveOverlayStatus.InvokingTool ||
                        status is LiveOverlayStatus.AwaitingConfirmation

                val confirmation =
                    resolvedThreadId?.let { id ->
                        confirmations.pending.entries.firstOrNull { it.value.threadId == id }
                    }?.let { PendingConfirmation(it.key, it.value) }

                LiveOverlayUiState(
                    isVisible = visible,
                    threadId = resolvedThreadId,
                    status = status,
                    invokingApp = invokingApp,
                    keepVisibleOnSystemDialogsClose = visible && isActiveConversation,
                    confirmation = confirmation,
                )
            }
                .stateIn(
                    scope = scope,
                    started = SharingStarted.Eagerly,
                    initialValue = LiveOverlayUiState(),
                )

        init {
            scope.launch {
                installedApps.value = withContext(ioDispatcher) { getInstalledAppsUseCase() }
            }
        }

        /** Handles UI and session-window events in unidirectional data flow. */
        fun onEvent(event: LiveOverlayUiEvent) {
            when (event) {
                is LiveOverlayUiEvent.OnSessionShown -> {
                    isVisible.value = true
                    val shouldKeepRunning =
                        event.threadId == null &&
                            event.targetPackageName == null &&
                            sessionJob?.isActive == true
                    if (!shouldKeepRunning) {
                        launchSession(
                            requestedThreadId = event.threadId,
                            requestedTargetPackageName = event.targetPackageName,
                        )
                    }
                }
                LiveOverlayUiEvent.OnSessionHidden,
                LiveOverlayUiEvent.OnStopClicked,
                -> stopAndHide()
                LiveOverlayUiEvent.OnRetryClicked -> retrySession()
                is LiveOverlayUiEvent.OnAnswerConfirmation -> answerConfirmation(event)
                is LiveOverlayUiEvent.OnAllowAlwaysConfirmation -> allowAlways(event)
            }
        }

        /** Only a request of this session's own thread can be answered from here. */
        private fun answerConfirmation(event: LiveOverlayUiEvent.OnAnswerConfirmation) {
            if (uiState.value.confirmation?.confirmationId != event.confirmationId) return
            resolveConfirmationUseCase(event.confirmationId, event.decision)
        }

        private fun allowAlways(event: LiveOverlayUiEvent.OnAllowAlwaysConfirmation) {
            if (uiState.value.confirmation?.confirmationId != event.confirmationId) return
            scope.launch { allowToolAlwaysUseCase(event.confirmationId) }
        }

        private fun stopAndHide() {
            sessionJob?.cancel()
            sessionJob = null
            localSessionState.value = LocalOverlaySessionState.Idle
            isVisible.value = false
        }

        private fun retrySession() {
            val current = localSessionState.value
            val retryThreadId =
                when (current) {
                    LocalOverlaySessionState.Idle -> null
                    is LocalOverlaySessionState.Preparing -> current.threadId
                    is LocalOverlaySessionState.Running -> current.threadId
                    is LocalOverlaySessionState.Failed -> current.threadId
                }
            val retryTargetPackageName =
                when (current) {
                    LocalOverlaySessionState.Idle -> null
                    is LocalOverlaySessionState.Preparing -> current.targetPackageName
                    is LocalOverlaySessionState.Running -> current.targetPackageName
                    is LocalOverlaySessionState.Failed -> current.targetPackageName
                }
            launchSession(
                requestedThreadId = retryThreadId,
                requestedTargetPackageName = retryTargetPackageName,
            )
        }

        private fun launchSession(
            requestedThreadId: String?,
            requestedTargetPackageName: String?,
        ) {
            val previousJob = sessionJob
            previousJob?.cancel()
            isVisible.value = true
            localSessionState.value =
                LocalOverlaySessionState.Preparing(
                    threadId = requestedThreadId,
                    targetPackageName = requestedTargetPackageName,
                )

            sessionJob =
                scope.launch {
                    previousJob?.join()
                    if (!checkAudioPermissionUseCase()) {
                        localSessionState.value =
                            LocalOverlaySessionState.Failed(
                                threadId = requestedThreadId,
                                targetPackageName = requestedTargetPackageName,
                                error = LiveOverlayStatus.Error.AudioPermissionRequired,
                            )
                        return@launch
                    }

                    val resolvedThreadId =
                        requestedThreadId ?: when (val created = createLiveThreadId()) {
                            is NewLiveThread.Created -> created.threadId
                            is NewLiveThread.NeedsConsent -> {
                                localSessionState.value =
                                    LocalOverlaySessionState.Failed(
                                        threadId = null,
                                        targetPackageName = requestedTargetPackageName,
                                        error = LiveOverlayStatus.Error.VoiceDestinationUnconfirmed(created.destination),
                                    )
                                return@launch
                            }
                        }

                    localSessionState.value =
                        LocalOverlaySessionState.Running(
                            threadId = resolvedThreadId,
                            targetPackageName = requestedTargetPackageName,
                        )

                    // Verified via checkAudioPermissionUseCase() immediately above.
                    @SuppressLint("MissingPermission")
                    val sessionFlow =
                        liveAgentOrchestrator.runSession(
                            threadId = resolvedThreadId,
                            targetPackageName = requestedTargetPackageName,
                        )

                    sessionFlow.collect { status ->
                        when (status) {
                            LiveAgentStatus.Ended -> {
                                localSessionState.value = LocalOverlaySessionState.Idle
                                isVisible.value = false
                            }
                            is LiveAgentStatus.Error -> {
                                localSessionState.value =
                                    LocalOverlaySessionState.Failed(
                                        threadId = resolvedThreadId,
                                        targetPackageName = requestedTargetPackageName,
                                        error =
                                            LiveOverlayStatus.Error.SessionFailed(status.message),
                                    )
                            }
                            LiveAgentStatus.Connecting,
                            LiveAgentStatus.Listening,
                            is LiveAgentStatus.InvokingTool,
                            is LiveAgentStatus.AwaitingConfirmation,
                            -> Unit
                        }
                    }
                }
        }

        /** The overlay can't ask the person where their voice may go, so a session on another provider is left to the app. */
        private suspend fun createLiveThreadId(): NewLiveThread {
            val selectedProvider = profiles.activeProviderType.first()
            val route = checkNotNull(llmProviderFactory.liveRouteFor(selectedProvider)) { "No provider supports live voice" }
            val liveModel = route.provider.liveModel
            val profile =
                checkNotNull(
                    providerResolver.readyProfileFor(liveModel.providerName) ?: providerResolver.profileFor(liveModel.providerName),
                ) {
                    "No profile for the live provider"
                }
            if (route.isDetour) return NewLiveThread.NeedsConsent(profile.destinationLabel)
            return NewLiveThread.Created(manageThreadsUseCase.createThread(profile, liveModel))
        }

        override fun close() {
            scope.cancel()
        }
    }

private sealed interface NewLiveThread {
    data class Created(val threadId: String) : NewLiveThread

    data class NeedsConsent(val destination: String) : NewLiveThread
}

private sealed interface LocalOverlaySessionState {
    data object Idle : LocalOverlaySessionState

    data class Preparing(
        val threadId: String?,
        val targetPackageName: String?,
    ) : LocalOverlaySessionState

    data class Running(
        val threadId: String,
        val targetPackageName: String?,
    ) : LocalOverlaySessionState

    data class Failed(
        val threadId: String?,
        val targetPackageName: String?,
        val error: LiveOverlayStatus.Error,
    ) : LocalOverlaySessionState
}

private fun LiveAgentStatus.toOverlayStatus(): LiveOverlayStatus? =
    when (this) {
        LiveAgentStatus.Connecting -> LiveOverlayStatus.Connecting
        LiveAgentStatus.Listening -> LiveOverlayStatus.Listening
        is LiveAgentStatus.InvokingTool ->
            LiveOverlayStatus.InvokingTool(
                functionId = functionId,
                packageName = packageName,
            )
        is LiveAgentStatus.AwaitingConfirmation ->
            LiveOverlayStatus.AwaitingConfirmation(
                functionId = functionId,
                packageName = packageName,
            )
        is LiveAgentStatus.Error -> LiveOverlayStatus.Error.SessionFailed(message)
        LiveAgentStatus.Ended -> null
    }
