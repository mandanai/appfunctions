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
package com.example.appfunctions.agent.llm.core

import com.example.appfunctions.agent.data.LlmModel
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.llm.core.ConversationItem.AssistantTurn

/** What the wire did for one request: the last HTTP status seen and how many attempts it took. */
data class TransportInfo(
    val httpStatus: Int?,
    val attempts: Int,
)

sealed interface LlmResponse {
    data class Success(
        val turn: AssistantTurn,
        val finishReason: FinishReason = FinishReason.STOP,
        val usage: TokenUsage? = null,
        val warnings: List<DroppedParameter> = emptyList(),
        val transport: TransportInfo? = null,
    ) : LlmResponse

    data class Failure(
        val error: LlmError,
        val transport: TransportInfo? = null,
    ) : LlmResponse
}

enum class FinishReason { STOP, TOOL_CALLS, LENGTH, CONTENT_FILTER, OTHER }

data class TokenUsage(
    val promptTokens: Int?,
    val completionTokens: Int?,
    val totalTokens: Int?,
)

/** A parameter the caller set that was left out of the request because the model can't take it. */
data class DroppedParameter(
    val parameter: GenerationParameter,
    val reason: String,
)

enum class NetworkFailureKind { DNS, TLS, CONNECT, SOCKET_TIMEOUT, REQUEST_TIMEOUT, OTHER }

sealed interface LlmError {
    val message: String

    data class NotConfigured(override val message: String) : LlmError

    data class Authentication(override val message: String) : LlmError

    /** [quotaExhausted] means waiting won't help: the account is out of quota or credit. */
    data class RateLimited(
        override val message: String,
        val retryAfterSeconds: Long? = null,
        val quotaExhausted: Boolean = false,
    ) : LlmError

    data class InvalidRequest(override val message: String) : LlmError

    data class Server(
        val status: Int,
        override val message: String,
        val retryAfterSeconds: Long? = null,
    ) : LlmError

    data class Network(
        override val message: String,
        val cause: Throwable? = null,
        val kind: NetworkFailureKind = NetworkFailureKind.OTHER,
    ) : LlmError {
        // The cause's own message can hold the request URL, so it must never reach a log through this.
        override fun toString(): String = "Network(message=$message, kind=$kind)"
    }

    data class Unsupported(val capability: String) : LlmError {
        override val message: String get() = "Not supported: $capability"
    }

    data class MalformedResponse(override val message: String) : LlmError
}

sealed interface LlmStreamEvent {
    data class TextDelta(val text: String) : LlmStreamEvent

    data class ReasoningDelta(val text: String) : LlmStreamEvent

    data class ToolCallDelta(
        val index: Int,
        val callId: String?,
        val name: String?,
        val argumentsFragment: String,
    ) : LlmStreamEvent

    data class Completed(val response: LlmResponse.Success) : LlmStreamEvent

    data class Failed(
        val error: LlmError,
        val transport: TransportInfo? = null,
    ) : LlmStreamEvent
}

sealed interface ConnectionTestResult {
    data class Success(val latencyMillis: Long) : ConnectionTestResult

    data class Failure(val error: LlmError) : ConnectionTestResult
}

data class ModelInfo(val id: String) {
    fun toLlmModel(provider: LlmProviderName): LlmModel = LlmModel(provider, id)
}

/** What a server itself lists as its models, with nothing added, for checking that a chosen model exists. */
sealed interface ModelProbeResult {
    data class Listed(val ids: List<String>) : ModelProbeResult

    /** The server has no model listing. */
    data object NotListed : ModelProbeResult

    data class Failure(val error: LlmError) : ModelProbeResult
}

sealed interface ModelDiscoveryResult {
    data class Success(val models: List<ModelInfo>) : ModelDiscoveryResult

    data class Unsupported(val reason: String) : ModelDiscoveryResult

    data class Failure(val error: LlmError) : ModelDiscoveryResult
}
