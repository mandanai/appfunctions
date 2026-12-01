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

import com.example.appfunctions.agent.data.LlmModel
import com.example.appfunctions.agent.data.db.entities.MessageEntity
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.domain.AgentStatus
import com.example.appfunctions.agent.domain.LiveAgentStatus
import com.example.appfunctions.agent.domain.appfunction.AppInfo
import com.example.appfunctions.agent.domain.chat.ToolCallRecord
import com.example.appfunctions.agent.domain.execution.ConfirmationDecision
import com.example.appfunctions.agent.domain.execution.ConfirmationState
import com.example.appfunctions.agent.llm.configuration.ProviderProfile

/** A model offered by one profile; the same model name can be offered by several profiles. */
data class ModelChoice(
    val profile: ProviderProfile,
    val model: LlmModel,
) {
    /** Whether [thread] runs this model on this profile; a thread from before profiles matches any profile offering the model. */
    fun isSelectedBy(thread: ThreadEntity): Boolean =
        model == thread.llmModel && (thread.providerSnapshot == null || thread.providerSnapshot.id == profile.id)
}

/** Represents the UI state for the Agent Demo screen. */
sealed class AgentUiState {
    object Loading : AgentUiState()

    data class Loaded(
        val currentThread: ThreadEntity? = null,
        val isCurrentThreadLive: Boolean = false,
        val messages: List<MessageEntity> = emptyList(),
        /** The tool calls made in this thread, shown among the messages in the order they happened. */
        val toolCalls: List<ToolCallRecord> = emptyList(),
        val timeline: List<ChatItemUi> = buildTimeline(messages, toolCalls),
        /** What the agent is doing on [currentThread] only; another thread's turn doesn't show here. */
        val status: AgentStatus = AgentStatus.Idle,
        val liveStatus: LiveAgentStatus? = null,
        val isAnotherThreadLiveBusy: Boolean = false,
        val liveSetupPrompt: LiveSetupPrompt? = null,
        val threads: List<ThreadEntity> = emptyList(),
        val activePendingActionIds: Set<String> = emptySet(),
        val confirmations: ConfirmationState = ConfirmationState(),
        val installedApps: List<AppInfo> = emptyList(),
        val availableModels: List<ModelChoice> = emptyList(),
        /** The choice for new threads among [availableModels]: the active profile's default model. */
        val defaultModel: ModelChoice? = null,
        /** A switch of this conversation to another destination, held until the person confirms it. */
        val pendingModelSwitch: PendingModelSwitch? = null,
    ) : AgentUiState() {
        /**
         * The choice for a new thread: the current thread's model and profile while [availableModels]
         * offers them, otherwise [defaultModel]. While no models are loaded, new threads keep the
         * current thread's own model and profile. A Live thread's model is never copied.
         */
        val newThreadModel: ModelChoice?
            get() {
                val thread = currentThread?.takeUnless { isCurrentThreadLive } ?: return defaultModel
                availableModels.firstOrNull { it.isSelectedBy(thread) }?.let { return it }
                if (availableModels.isNotEmpty()) return defaultModel
                return thread.providerSnapshot?.let { ModelChoice(it, thread.llmModel) } ?: defaultModel
            }
    }
}

/** Moving a conversation that already has messages to [choice] sends them to [destination]. */
data class PendingModelSwitch(
    val choice: ModelChoice,
    val destination: String,
)

/** Setup prompt or launch request emitted when starting a Live voice session. */
sealed class LiveSetupPrompt {
    data class RequestAudioPermission(val targetPackageName: String? = null) : LiveSetupPrompt()

    data class SelectDigitalAssistant(val targetPackageName: String? = null) : LiveSetupPrompt()

    /** Voice would go to [destination], not the provider the person is using; it starts only once they agree. */
    data class ConfirmVoiceDestination(
        val destination: String,
        val targetPackageName: String? = null,
    ) : LiveSetupPrompt()

    data class LaunchAssistSession(
        val threadId: String,
        val targetPackageName: String? = null,
    ) : LiveSetupPrompt()

    data object AudioPermissionDenied : LiveSetupPrompt()

    data object AssistantNotSelected : LiveSetupPrompt()

    data object AssistantSettingsUnavailable : LiveSetupPrompt()

    data object AssistLaunchFailed : LiveSetupPrompt()
}

/** Represents UI events for the Agent Demo screen. */
sealed class AgentUiEvent {
    data class OnSendMessage(
        val text: String,
        val targetPackageName: String? = null,
    ) : AgentUiEvent()

    data class OnModelSelected(val choice: ModelChoice) : AgentUiEvent()

    data class OnCreateThread(val choice: ModelChoice) : AgentUiEvent()

    data object OnConfirmModelSwitch : AgentUiEvent()

    data object OnDismissModelSwitch : AgentUiEvent()

    /** Leaves the current thread as it is and starts a new one on the model the person picked. */
    data object OnStartNewThreadForModelSwitch : AgentUiEvent()

    data class OnConfirmVoiceDestination(val targetPackageName: String? = null) : AgentUiEvent()

    data class OnThreadSelected(val threadId: String) : AgentUiEvent()

    data class OnConfirmAction(val pendingIntentId: String) : AgentUiEvent()

    data class OnAnswerConfirmation(
        val confirmationId: String,
        val decision: ConfirmationDecision,
    ) : AgentUiEvent()

    data class OnAllowAlwaysConfirmation(val confirmationId: String) : AgentUiEvent()

    data object OnStopAgent : AgentUiEvent()

    data class OnStartLiveSession(val targetPackageName: String? = null) : AgentUiEvent()

    data class OnLiveSessionLaunchResult(val isLaunched: Boolean) : AgentUiEvent()

    data class OnAudioPermissionResult(val isGranted: Boolean) : AgentUiEvent()

    data object OnAssistantSettingsReturned : AgentUiEvent()

    data object OnAssistantSettingsUnavailable : AgentUiEvent()

    data object OnDismissLiveSetupPrompt : AgentUiEvent()
}
