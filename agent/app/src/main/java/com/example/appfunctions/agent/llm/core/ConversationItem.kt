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

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.ToolOutputImage
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonObject

/** One entry of a thread's provider-neutral transcript, persisted so any provider can replay it. */
@Serializable
sealed interface ConversationItem {
    @Serializable
    @SerialName("user")
    data class UserMessage(val text: String) : ConversationItem

    @Serializable
    @SerialName("assistant")
    data class AssistantTurn(
        val parts: List<AssistantPart>,
        val origin: ProviderOrigin? = null,
    ) : ConversationItem {
        val toolCalls: List<AssistantPart.ToolCall> get() = parts.filterIsInstance<AssistantPart.ToolCall>()
    }

    @Serializable
    @SerialName("tool_results")
    data class ToolResults(val results: List<ToolResult>) : ConversationItem
}

@Serializable
sealed interface AssistantPart {
    @Serializable
    @SerialName("text")
    data class Text(val text: String) : AssistantPart

    @Serializable
    @SerialName("reasoning")
    data class Reasoning(val text: String) : AssistantPart

    /**
     * A call as the model made it: [wireName] and [rawArguments] are kept verbatim, and
     * [functionId] is null when the name matched none of the declared tools.
     */
    @Serializable
    @SerialName("tool_call")
    data class ToolCall(
        val callId: String,
        val wireName: String,
        val rawArguments: String,
        val packageName: String? = null,
        val functionId: String? = null,
    ) : AssistantPart
}

/**
 * The provider's own assistant item, replayed verbatim to the same provider so opaque fields such
 * as reasoning content survive a round trip. [profileId] names the profile that produced it, since
 * another profile of the same type may be a different server or account; items saved before
 * profiles existed have none.
 */
@Serializable
data class ProviderOrigin(
    val providerType: LlmProviderName,
    val model: String,
    val raw: JsonObject,
    val profileId: String? = null,
) {
    /** Whether [profileId] of [type] produced this item; an item without a profile id matches any profile of its type. */
    fun isFrom(
        type: LlmProviderName,
        profileId: String,
    ): Boolean = providerType == type && (this.profileId == null || this.profileId == profileId)
}

/** What is known about whether a tool call took effect; only [SUCCEEDED] confirms that it did. */
@Serializable
enum class ToolOutcome {
    @SerialName("succeeded")
    SUCCEEDED,

    @SerialName("failed")
    FAILED,

    @SerialName("not_executed")
    NOT_EXECUTED,

    @SerialName("uncertain")
    UNCERTAIN,

    @SerialName("rejected")
    REJECTED,
}

/**
 * The outcome of one tool call. Image bytes are not persisted; only [imageCount] is. [reason] is a
 * machine-readable code for any [status] other than [ToolOutcome.SUCCEEDED].
 */
@Serializable
data class ToolResult(
    val callId: String,
    val wireName: String,
    val functionId: String,
    val result: String,
    val imageCount: Int = 0,
    val status: ToolOutcome = ToolOutcome.SUCCEEDED,
    val reason: String? = null,
    @Transient val images: List<ToolOutputImage> = emptyList(),
    /** How long running the call took; null for a call that was never run, or one saved before this was recorded. */
    val durationMillis: Long? = null,
)
