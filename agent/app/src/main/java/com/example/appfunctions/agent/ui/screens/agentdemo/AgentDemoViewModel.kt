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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.appfunctions.agent.MainActivity
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.db.entities.MessageProcessingStatus
import com.example.appfunctions.agent.data.db.entities.MessageRole
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.domain.ActiveLiveSession
import com.example.appfunctions.agent.domain.AgentOrchestrator
import com.example.appfunctions.agent.domain.AgentStatus
import com.example.appfunctions.agent.domain.LiveAgentOrchestrator
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.domain.appfunction.AppInfo
import com.example.appfunctions.agent.domain.appfunction.GetAppFunctionsParams
import com.example.appfunctions.agent.domain.appfunction.GetAppFunctionsUseCase
import com.example.appfunctions.agent.domain.appfunction.GetInstalledAppsUseCase
import com.example.appfunctions.agent.domain.chat.GetChatHistoryUseCase
import com.example.appfunctions.agent.domain.chat.ManageThreadsUseCase
import com.example.appfunctions.agent.domain.chat.ObserveToolCallsUseCase
import com.example.appfunctions.agent.domain.chat.SendMessageUseCase
import com.example.appfunctions.agent.domain.execution.AllowToolAlwaysUseCase
import com.example.appfunctions.agent.domain.execution.ConfirmationState
import com.example.appfunctions.agent.domain.execution.ObserveConfirmationsUseCase
import com.example.appfunctions.agent.domain.execution.ResolveConfirmationUseCase
import com.example.appfunctions.agent.domain.live.CheckAudioPermissionUseCase
import com.example.appfunctions.agent.domain.live.CheckVoiceServiceActiveUseCase
import com.example.appfunctions.agent.domain.liveRouteFor
import com.example.appfunctions.agent.domain.pendingintent.ConsumePendingIntentUseCase
import com.example.appfunctions.agent.domain.pendingintent.LaunchPendingIntentUseCase
import com.example.appfunctions.agent.domain.pendingintent.ObserveActivePendingIntentsUseCase
import com.example.appfunctions.agent.llm.configuration.ProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.ProviderResolver
import com.example.appfunctions.agent.llm.configuration.activeProviderType
import com.example.appfunctions.agent.llm.configuration.destinationLabel
import com.example.appfunctions.agent.llm.configuration.endpointKey
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.llm.core.ModelInfo
import com.example.appfunctions.agent.llm.core.resolveDefaultModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class AgentDemoViewModel
    @Inject
    constructor(
        private val savedStateHandle: SavedStateHandle,
        private val getChatHistoryUseCase: GetChatHistoryUseCase,
        private val manageThreadsUseCase: ManageThreadsUseCase,
        private val sendMessageUseCase: SendMessageUseCase,
        private val agentOrchestrator: AgentOrchestrator,
        private val liveAgentOrchestrator: LiveAgentOrchestrator,
        private val checkAudioPermissionUseCase: CheckAudioPermissionUseCase,
        private val checkVoiceServiceActiveUseCase: CheckVoiceServiceActiveUseCase,
        private val profiles: ProviderProfileRepository,
        private val llmProviderFactory: LlmProviderFactory,
        private val providerResolver: ProviderResolver,
        private val observeActivePendingIntentsUseCase: ObserveActivePendingIntentsUseCase,
        private val launchPendingIntentUseCase: LaunchPendingIntentUseCase,
        private val consumePendingIntentUseCase: ConsumePendingIntentUseCase,
        private val getInstalledAppsUseCase: GetInstalledAppsUseCase,
        private val getAppFunctionsUseCase: GetAppFunctionsUseCase,
        private val observeConfirmationsUseCase: ObserveConfirmationsUseCase,
        private val resolveConfirmationUseCase: ResolveConfirmationUseCase,
        private val allowToolAlwaysUseCase: AllowToolAlwaysUseCase,
        private val observeToolCallsUseCase: ObserveToolCallsUseCase,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow<AgentUiState>(AgentUiState.Loading)
        val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

        private val installedApps = MutableStateFlow<List<AppInfo>>(emptyList())
        private val modelChoices = MutableStateFlow(ModelChoices())
        private val liveSetupPrompt = MutableStateFlow<LiveSetupPrompt?>(null)

        private var observationJob: Job? = null
        private var createLiveThreadJob: Job? = null

        init {
            viewModelScope.launch {
                combine(providerResolver.readyConfigurations(), profiles.activeProfile) { configurations, active ->
                    configurations to active
                }.collectLatest { (configurations, active) ->
                    val choicesByProfile =
                        configurations.map { configuration ->
                            val profile = configuration.profile
                            // Only the profile in use is contacted; another profile's models are not requested until it is activated.
                            if (profile.id != active.id) {
                                val configured = profile.modelId?.takeIf { it.isNotBlank() }
                                return@map profile.id to
                                    ModelChoices(
                                        availableModels =
                                            listOfNotNull(
                                                configured?.let {
                                                    ModelChoice(
                                                        profile,
                                                        ModelInfo(it).toLlmModel(configuration.providerType),
                                                    )
                                                },
                                            ),
                                    )
                            }
                            val provider = llmProviderFactory.create(configuration)
                            val models =
                                (provider.listModels() as? ModelDiscoveryResult.Success)
                                    ?.models
                                    .orEmpty()
                                    .map { it.toLlmModel(configuration.providerType) }
                            profile.id to
                                ModelChoices(
                                    availableModels = models.map { ModelChoice(profile, it) },
                                    defaultModel = provider.resolveDefaultModel(models)?.let { ModelChoice(profile, it) },
                                )
                        }
                    val choices =
                        ModelChoices(
                            availableModels = choicesByProfile.flatMap { it.second.availableModels },
                            // New threads never default to another profile, even when the active one lists nothing.
                            defaultModel = choicesByProfile.firstOrNull { it.first == active.id }?.second?.defaultModel,
                        )
                    modelChoices.value = choices
                    val defaultModel = choices.defaultModel
                    if (defaultModel != null && manageThreadsUseCase.getThreads().first().isEmpty()) {
                        createAndSelectThread(defaultModel)
                    }
                }
            }

            viewModelScope.launch {
                getAppFunctionsUseCase(
                    GetAppFunctionsParams(includeInternalTools = false),
                ).collect { toolsMap ->
                    val allTools = toolsMap.values.flatten()
                    val packagesWithTools = allTools.map { it.packageName }.toSet()
                    val filteredApps =
                        withContext(Dispatchers.IO) {
                            getInstalledAppsUseCase().filter { it.packageName in packagesWithTools }
                        }
                    installedApps.value = filteredApps
                }
            }

            viewModelScope.launch {
                _uiState
                    .map { (it as? AgentUiState.Loaded)?.currentThread?.threadId }
                    .distinctUntilChanged()
                    .flatMapLatest { threadId -> threadId?.let(agentOrchestrator::statusOf) ?: flowOf(AgentStatus.Idle) }
                    .collect { status ->
                        val currentState = _uiState.value
                        if (currentState is AgentUiState.Loaded && currentState.status != status) {
                            _uiState.value = currentState.copy(status = status)
                        }
                    }
            }

            viewModelScope.launch {
                observeConfirmationsUseCase().collect { confirmations ->
                    val currentState = _uiState.value
                    if (currentState is AgentUiState.Loaded) {
                        _uiState.value = currentState.copy(confirmations = confirmations)
                    }
                }
            }

            viewModelScope.launch {
                observeActivePendingIntentsUseCase().collect { activePendingActionIds ->
                    val currentState = _uiState.value
                    if (currentState is AgentUiState.Loaded) {
                        _uiState.value =
                            currentState.copy(activePendingActionIds = activePendingActionIds)
                    }
                }
            }

            viewModelScope.launch {
                combine(
                    combine(
                        manageThreadsUseCase.getThreads(),
                        profiles.activeProviderType,
                        liveAgentOrchestrator.activeSession,
                    ) { threads, provider, activeLiveSession ->
                        AgentStatusSnapshot(threads, provider, activeLiveSession)
                    },
                    savedStateHandle.getStateFlow<String?>(MainActivity.ARG_THREAD_ID, null),
                    installedApps,
                    modelChoices,
                    liveSetupPrompt,
                ) {
                        snapshot,
                        targetThreadId,
                        apps,
                        choices,
                        setupPrompt,
                    ->
                    ThreadConfig(
                        threads = snapshot.threads,
                        provider = snapshot.provider,
                        activeLiveSession = snapshot.activeLiveSession,
                        targetThreadId = targetThreadId,
                        installedApps = apps,
                        modelChoices = choices,
                        liveSetupPrompt = setupPrompt,
                    )
                }
                    .collectLatest { config ->
                        val currentThread =
                            config.threads.find { it.threadId == config.targetThreadId }
                                ?: config.threads.firstOrNull()

                        val previousThreadId =
                            (_uiState.value as? AgentUiState.Loaded)?.currentThread?.threadId

                        val activeLiveSession = config.activeLiveSession
                        val liveStatusForCurrentThread =
                            if (
                                currentThread != null &&
                                activeLiveSession?.threadId == currentThread.threadId
                            ) {
                                activeLiveSession.status
                            } else {
                                null
                            }
                        val isAnotherThreadLiveBusy =
                            activeLiveSession != null &&
                                activeLiveSession.threadId != currentThread?.threadId

                        val currentLoadedState = _uiState.value as? AgentUiState.Loaded
                        val isSameThread = currentThread != null && currentThread.threadId == previousThreadId
                        val isCurrentThreadLive =
                            currentThread != null &&
                                currentThread.llmModel ==
                                llmProviderFactory
                                    .getLiveProvider(currentThread.llmModel.providerName)
                                    ?.liveModel
                        _uiState.value =
                            AgentUiState.Loaded(
                                currentThread = currentThread,
                                isCurrentThreadLive = isCurrentThreadLive,
                                messages = if (isSameThread) currentLoadedState?.messages ?: emptyList() else emptyList(),
                                toolCalls = if (isSameThread) currentLoadedState?.toolCalls ?: emptyList() else emptyList(),
                                timeline = if (isSameThread) currentLoadedState?.timeline ?: emptyList() else emptyList(),
                                status = if (isSameThread) currentLoadedState?.status ?: AgentStatus.Idle else AgentStatus.Idle,
                                liveStatus = liveStatusForCurrentThread,
                                isAnotherThreadLiveBusy = isAnotherThreadLiveBusy,
                                liveSetupPrompt = config.liveSetupPrompt,
                                threads = config.threads,
                                activePendingActionIds =
                                    currentLoadedState?.activePendingActionIds ?: emptySet(),
                                confirmations = currentLoadedState?.confirmations ?: ConfirmationState(),
                                installedApps = config.installedApps,
                                availableModels = config.modelChoices.availableModels,
                                defaultModel = config.modelChoices.defaultModel,
                                pendingModelSwitch = currentLoadedState?.pendingModelSwitch,
                            )

                        if (currentThread == null) {
                            observationJob?.cancel()
                            observationJob = null
                        } else if (observationJob == null || previousThreadId != currentThread.threadId) {
                            observationJob?.cancel()
                            observationJob =
                                viewModelScope.launch {
                                    launch {
                                        getChatHistoryUseCase(currentThread.threadId).collect {
                                                messages ->
                                            val currentState = _uiState.value
                                            if (currentState is AgentUiState.Loaded) {
                                                _uiState.value =
                                                    currentState.copy(
                                                        messages = messages,
                                                        timeline = buildTimeline(messages, currentState.toolCalls),
                                                    )
                                            }
                                        }
                                    }
                                    launch {
                                        observeToolCallsUseCase(currentThread.threadId).collect { toolCalls ->
                                            val currentState = _uiState.value
                                            if (currentState is AgentUiState.Loaded) {
                                                _uiState.value =
                                                    currentState.copy(
                                                        toolCalls = toolCalls,
                                                        timeline = buildTimeline(currentState.messages, toolCalls),
                                                    )
                                            }
                                        }
                                    }
                                    launch {
                                        agentOrchestrator.observeAndProcessMessages(
                                            currentThread.threadId,
                                        )
                                    }
                                }
                        }
                    }
            }
        }

        fun onEvent(event: AgentUiEvent) {
            val currentState = _uiState.value
            when (event) {
                is AgentUiEvent.OnSendMessage -> {
                    val currentThread =
                        (currentState as? AgentUiState.Loaded)
                            ?.takeUnless { it.isCurrentThreadLive }
                            ?.currentThread
                    if (currentThread != null) {
                        viewModelScope.launch {
                            sendMessageUseCase(
                                threadId = currentThread.threadId,
                                role = MessageRole.USER,
                                textContent = event.text,
                                processingStatus = MessageProcessingStatus.PENDING_AGENT_RESPONSE,
                                targetPackageName = event.targetPackageName,
                            )
                        }
                    }
                }
                is AgentUiEvent.OnModelSelected -> {
                    if (currentState is AgentUiState.Loaded) {
                        viewModelScope.launch {
                            val currentThread = currentState.currentThread
                            if (currentThread != null && !currentState.isCurrentThreadLive) {
                                if (currentState.messages.isNotEmpty() && changesDestination(currentThread, event.choice)) {
                                    _uiState.value =
                                        currentState.copy(
                                            pendingModelSwitch = PendingModelSwitch(event.choice, event.choice.profile.destinationLabel),
                                        )
                                } else {
                                    manageThreadsUseCase.rebindThread(currentThread.threadId, event.choice.profile, event.choice.model)
                                }
                            } else {
                                createAndSelectThread(event.choice)
                            }
                        }
                    }
                }
                AgentUiEvent.OnConfirmModelSwitch -> {
                    val loaded = currentState as? AgentUiState.Loaded
                    val pending = loaded?.pendingModelSwitch
                    val thread = loaded?.currentThread
                    if (loaded != null && pending != null && thread != null) {
                        _uiState.value = loaded.copy(pendingModelSwitch = null)
                        viewModelScope.launch {
                            manageThreadsUseCase.rebindThread(thread.threadId, pending.choice.profile, pending.choice.model)
                        }
                    }
                }
                AgentUiEvent.OnStartNewThreadForModelSwitch -> {
                    val loaded = currentState as? AgentUiState.Loaded
                    val pending = loaded?.pendingModelSwitch
                    if (loaded != null && pending != null) {
                        _uiState.value = loaded.copy(pendingModelSwitch = null)
                        viewModelScope.launch { createAndSelectThread(pending.choice) }
                    }
                }
                AgentUiEvent.OnDismissModelSwitch -> {
                    (currentState as? AgentUiState.Loaded)?.let { _uiState.value = it.copy(pendingModelSwitch = null) }
                }
                is AgentUiEvent.OnConfirmVoiceDestination -> {
                    liveSetupPrompt.value = null
                    launchNewLiveSession(event.targetPackageName, consented = true)
                }
                is AgentUiEvent.OnCreateThread -> {
                    viewModelScope.launch { createAndSelectThread(event.choice) }
                }
                is AgentUiEvent.OnThreadSelected -> {
                    savedStateHandle[MainActivity.ARG_THREAD_ID] = event.threadId
                }
                is AgentUiEvent.OnConfirmAction -> {
                    val pendingIntent = consumePendingIntentUseCase(event.pendingIntentId)
                    if (pendingIntent != null) {
                        launchPendingIntentUseCase(pendingIntent)
                    }
                }
                is AgentUiEvent.OnAnswerConfirmation -> {
                    resolveConfirmationUseCase(event.confirmationId, event.decision)
                }
                is AgentUiEvent.OnAllowAlwaysConfirmation -> {
                    viewModelScope.launch { allowToolAlwaysUseCase(event.confirmationId) }
                }
                is AgentUiEvent.OnStopAgent -> {
                    (currentState as? AgentUiState.Loaded)?.currentThread?.let { agentOrchestrator.cancelCurrentTurn(it.threadId) }
                }
                is AgentUiEvent.OnStartLiveSession -> {
                    tryStartLiveSession(event.targetPackageName)
                }
                is AgentUiEvent.OnLiveSessionLaunchResult -> {
                    val pendingThreadId =
                        savedStateHandle.get<String?>(KEY_PENDING_LAUNCH_THREAD_ID)
                    val previousThreadId =
                        savedStateHandle.get<String?>(KEY_PREVIOUS_THREAD_ID)
                    clearPendingLaunchThread()
                    if (event.isLaunched) {
                        liveSetupPrompt.value = null
                    } else {
                        savedStateHandle[MainActivity.ARG_THREAD_ID] = previousThreadId
                        if (pendingThreadId != null) {
                            viewModelScope.launch {
                                manageThreadsUseCase.deleteThread(pendingThreadId)
                            }
                        }
                        liveSetupPrompt.value = LiveSetupPrompt.AssistLaunchFailed
                    }
                }
                is AgentUiEvent.OnAudioPermissionResult -> {
                    val pendingTarget =
                        savedStateHandle.get<String?>(KEY_PENDING_LIVE_TARGET_PACKAGE)
                    if (event.isGranted) {
                        liveSetupPrompt.value = null
                        tryStartLiveSession(pendingTarget)
                    } else {
                        clearPendingLiveTarget()
                        liveSetupPrompt.value = LiveSetupPrompt.AudioPermissionDenied
                    }
                }
                AgentUiEvent.OnAssistantSettingsReturned -> {
                    val pendingTarget =
                        savedStateHandle.get<String?>(KEY_PENDING_LIVE_TARGET_PACKAGE)
                    clearPendingLiveTarget()
                    if (checkVoiceServiceActiveUseCase()) {
                        launchNewLiveSession(pendingTarget)
                    } else {
                        liveSetupPrompt.value = LiveSetupPrompt.AssistantNotSelected
                    }
                }
                AgentUiEvent.OnAssistantSettingsUnavailable -> {
                    clearPendingLiveTarget()
                    liveSetupPrompt.value = LiveSetupPrompt.AssistantSettingsUnavailable
                }
                AgentUiEvent.OnDismissLiveSetupPrompt -> {
                    clearPendingLiveTarget()
                    liveSetupPrompt.value = null
                }
            }
        }

        private fun tryStartLiveSession(targetPackageName: String?) {
            if (
                liveAgentOrchestrator.activeSession.value != null ||
                agentOrchestrator.status.value != AgentStatus.Idle
            ) {
                return
            }
            if (!checkAudioPermissionUseCase()) {
                savedStateHandle[KEY_PENDING_LIVE_TARGET_PACKAGE] = targetPackageName
                liveSetupPrompt.value = LiveSetupPrompt.RequestAudioPermission(targetPackageName)
                return
            }
            if (!checkVoiceServiceActiveUseCase()) {
                savedStateHandle[KEY_PENDING_LIVE_TARGET_PACKAGE] = targetPackageName
                liveSetupPrompt.value = LiveSetupPrompt.SelectDigitalAssistant(targetPackageName)
                return
            }
            clearPendingLiveTarget()
            launchNewLiveSession(targetPackageName)
        }

        private fun launchNewLiveSession(
            targetPackageName: String?,
            consented: Boolean = false,
        ) {
            if (
                createLiveThreadJob?.isActive == true ||
                savedStateHandle.get<String?>(KEY_PENDING_LAUNCH_THREAD_ID) != null
            ) {
                return
            }
            createLiveThreadJob =
                viewModelScope.launch {
                    val previousThreadId =
                        (_uiState.value as? AgentUiState.Loaded)?.currentThread?.threadId
                    val selectedProvider = profiles.activeProviderType.first()
                    val route = llmProviderFactory.liveRouteFor(selectedProvider) ?: return@launch
                    val liveModel = route.provider.liveModel
                    val liveProfile =
                        providerResolver.readyProfileFor(liveModel.providerName)
                            ?: providerResolver.profileFor(liveModel.providerName)
                            ?: return@launch
                    if (route.isDetour && !consented) {
                        liveSetupPrompt.value = LiveSetupPrompt.ConfirmVoiceDestination(liveProfile.destinationLabel, targetPackageName)
                        return@launch
                    }
                    val liveThreadId = manageThreadsUseCase.createThread(liveProfile, liveModel)
                    savedStateHandle[KEY_PENDING_LAUNCH_THREAD_ID] = liveThreadId
                    savedStateHandle[KEY_PREVIOUS_THREAD_ID] = previousThreadId
                    savedStateHandle[MainActivity.ARG_THREAD_ID] = liveThreadId
                    liveSetupPrompt.value =
                        LiveSetupPrompt.LaunchAssistSession(
                            threadId = liveThreadId,
                            targetPackageName = targetPackageName,
                        )
                }
        }

        private fun clearPendingLiveTarget() {
            savedStateHandle.remove<String?>(KEY_PENDING_LIVE_TARGET_PACKAGE)
        }

        private fun clearPendingLaunchThread() {
            savedStateHandle.remove<String?>(KEY_PENDING_LAUNCH_THREAD_ID)
            savedStateHandle.remove<String?>(KEY_PREVIOUS_THREAD_ID)
        }

        /** Whether [choice] sends [thread]'s messages somewhere other than where it has been going. */
        private fun changesDestination(
            thread: ThreadEntity,
            choice: ModelChoice,
        ): Boolean {
            val from = thread.providerSnapshot?.endpointKey ?: return thread.llmModel.providerName != choice.profile.providerType
            return from != choice.profile.endpointKey
        }

        private suspend fun createAndSelectThread(choice: ModelChoice) {
            val threadId = manageThreadsUseCase.createThread(choice.profile, choice.model)
            savedStateHandle[MainActivity.ARG_THREAD_ID] = threadId
        }

        private companion object {
            const val KEY_PENDING_LIVE_TARGET_PACKAGE = "pending_live_target_package"
            const val KEY_PENDING_LAUNCH_THREAD_ID = "pending_launch_live_thread_id"
            const val KEY_PREVIOUS_THREAD_ID = "previous_thread_id_before_live"
        }
    }

private data class AgentStatusSnapshot(
    val threads: List<ThreadEntity>,
    val provider: LlmProviderName,
    val activeLiveSession: ActiveLiveSession?,
)

private data class ThreadConfig(
    val threads: List<ThreadEntity>,
    val provider: LlmProviderName,
    val activeLiveSession: ActiveLiveSession?,
    val targetThreadId: String?,
    val installedApps: List<AppInfo>,
    val modelChoices: ModelChoices,
    val liveSetupPrompt: LiveSetupPrompt?,
)

/** The models the picker offers, and the default model among them for new threads. */
private data class ModelChoices(
    val availableModels: List<ModelChoice> = emptyList(),
    val defaultModel: ModelChoice? = null,
)
