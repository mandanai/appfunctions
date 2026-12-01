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
package com.example.appfunctions.agent.domain.diagnostics

import com.example.appfunctions.agent.di.ApplicationScope
import com.example.appfunctions.agent.domain.execution.TurnClock
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.LlmRequest
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.security.Redactor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

sealed interface PayloadInspectionState {
    /** Release builds: the feature does not exist. */
    data object Unavailable : PayloadInspectionState

    data object Inactive : PayloadInspectionState

    data class Active(val expiresAtMillis: Long) : PayloadInspectionState
}

/** What one model request carried and returned, as text, after the data policy and redaction. */
data class CapturedPayload(
    val correlationId: String,
    val iteration: Int,
    val request: String,
    val response: String,
)

/**
 * A development aid that keeps the prompts and replies of recent requests so a developer can read them.
 * That is sensitive: it is off until someone turns it on in a debug build, it turns itself off after
 * [ACTIVE_MILLIS], and what it holds stays in memory, is never stored or exported, and is gone with the process.
 */
@Singleton
class PayloadInspectionStore
    @Inject
    constructor(
        private val environment: DiagnosticsEnvironment,
        private val clock: TurnClock,
        @ApplicationScope private val scope: CoroutineScope,
    ) {
        private val _state =
            MutableStateFlow<PayloadInspectionState>(
                if (environment.isDebugBuild) PayloadInspectionState.Inactive else PayloadInspectionState.Unavailable,
            )
        private val _payloads = MutableStateFlow<List<CapturedPayload>>(emptyList())
        private var expiry: Job? = null

        val state: StateFlow<PayloadInspectionState> = _state.asStateFlow()
        val payloads: StateFlow<List<CapturedPayload>> = _payloads.asStateFlow()

        /** Starts capturing for [ACTIVE_MILLIS]; returns false where the feature does not exist. */
        @Synchronized
        fun activate(): Boolean {
            if (!environment.isDebugBuild) return false
            expiry?.cancel()
            _state.value = PayloadInspectionState.Active(clock.nowMillis() + ACTIVE_MILLIS)
            expiry =
                scope.launch {
                    delay(ACTIVE_MILLIS)
                    deactivate()
                }
            return true
        }

        /** Stops capturing and forgets everything captured. */
        @Synchronized
        fun deactivate() {
            expiry?.cancel()
            expiry = null
            _payloads.value = emptyList()
            if (environment.isDebugBuild) _state.value = PayloadInspectionState.Inactive
        }

        /** Keeps [request] and [response] when capturing is on, and does nothing otherwise. */
        fun capture(
            correlationId: String,
            iteration: Int,
            request: LlmRequest,
            response: LlmResponse,
        ) {
            if (_state.value !is PayloadInspectionState.Active || correlationId.isEmpty()) return
            val payload = CapturedPayload(correlationId, iteration, render(request), render(response))
            _payloads.update { (it + payload).takeLast(MAX_PAYLOADS) }
        }

        private fun render(request: LlmRequest): String =
            safe(
                buildString {
                    appendLine("model: ${request.model}")
                    appendLine("options: ${request.options}")
                    appendLine("tools: ${request.toolSet.registry.declarations.joinToString { it.ref.functionId }}")
                    appendLine("system instruction:")
                    appendLine(request.systemInstruction)
                    request.conversation.forEach { appendLine(render(it)) }
                },
            )

        private fun render(item: ConversationItem): String =
            when (item) {
                is ConversationItem.UserMessage -> "user: ${item.text}"
                is ConversationItem.AssistantTurn ->
                    "assistant: " +
                        item.parts.joinToString(" | ") {
                            when (it) {
                                is AssistantPart.Text -> it.text
                                is AssistantPart.Reasoning -> "[reasoning ${it.text.length} chars]"
                                is AssistantPart.ToolCall -> "call ${it.wireName}(${it.rawArguments}) #${it.callId}"
                            }
                        }
                is ConversationItem.ToolResults ->
                    item.results.joinToString("\n") { "tool result #${it.callId} ${it.wireName} [${it.status}]: ${it.result}" }
            }

        private fun render(response: LlmResponse): String =
            safe(
                when (response) {
                    is LlmResponse.Success ->
                        "finish: ${response.finishReason}\nusage: ${response.usage}\n" +
                            response.turn.parts.joinToString("\n") {
                                when (it) {
                                    is AssistantPart.Text -> "text: ${it.text}"
                                    is AssistantPart.Reasoning -> "[reasoning ${it.text.length} chars]"
                                    is AssistantPart.ToolCall -> "call ${it.wireName}(${it.rawArguments}) #${it.callId}"
                                }
                            }
                    is LlmResponse.Failure -> "error: ${response.error}"
                },
            )

        private fun safe(text: String): String = Redactor.Default.redactText(text).take(MAX_PAYLOAD_CHARS)

        companion object {
            const val ACTIVE_MILLIS = 3_600_000L
            const val MAX_PAYLOADS = 20
            const val MAX_PAYLOAD_CHARS = 32_768
        }
    }
