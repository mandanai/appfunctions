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
package com.example.appfunctions.agent.llm.openai

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.ToolResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Response-only fields that strict servers reject when an assistant message is sent back. */
private val RESPONSE_ONLY_KEYS = setOf("refusal", "annotations", "audio", "index")

/**
 * Renders a neutral transcript as Chat Completions messages; [toolName] maps a call to the name sent
 * for it. Only turns from [profileId] are replayed verbatim, since another profile may be another server,
 * and the calls of any other turn get fresh ids: a foreign id may not be one this server accepts.
 */
internal fun renderMessages(
    systemInstruction: String,
    conversation: List<ConversationItem>,
    profileId: String,
    toolName: (AssistantPart.ToolCall) -> String,
): List<JsonObject> =
    buildList {
        if (systemInstruction.isNotBlank()) add(message("system", systemInstruction))
        var foreignCalls = 0
        var turnIds = emptyMap<String, String>()
        for (item in conversation) {
            when (item) {
                is ConversationItem.UserMessage -> add(message("user", item.text))
                is ConversationItem.AssistantTurn -> {
                    turnIds =
                        if (item.isFrom(profileId)) {
                            emptyMap()
                        } else {
                            item.toolCalls.associate { it.callId to "$FOREIGN_CALL_ID_PREFIX${foreignCalls++}" }
                        }
                    renderAssistant(item, profileId, turnIds, toolName)?.let(::add)
                }
                is ConversationItem.ToolResults -> item.results.forEach { add(toolMessage(it, turnIds[it.callId] ?: it.callId)) }
            }
        }
    }

private const val FOREIGN_CALL_ID_PREFIX = "ext_call_"

private fun ConversationItem.AssistantTurn.isFrom(profileId: String): Boolean =
    origin?.isFrom(LlmProviderName.OPENAI_COMPATIBLE, profileId) == true

private fun message(
    role: String,
    content: String,
): JsonObject =
    buildJsonObject {
        put("role", role)
        put("content", content)
    }

/** The same profile's own message is replayed verbatim so opaque fields such as reasoning survive. */
private fun renderAssistant(
    turn: ConversationItem.AssistantTurn,
    profileId: String,
    callIds: Map<String, String>,
    toolName: (AssistantPart.ToolCall) -> String,
): JsonObject? {
    val origin = turn.origin
    if (origin != null && turn.isFrom(profileId)) {
        return JsonObject(origin.raw.filterNot { (key, value) -> key in RESPONSE_ONLY_KEYS && value.isEmptyValue() })
    }
    val text = turn.parts.filterIsInstance<AssistantPart.Text>().joinToString("\n") { it.text }
    val calls = turn.toolCalls
    if (text.isBlank() && calls.isEmpty()) return null
    return buildJsonObject {
        put("role", "assistant")
        put("content", if (text.isBlank()) JsonNull else JsonPrimitive(text))
        if (calls.isNotEmpty()) {
            put(
                "tool_calls",
                buildJsonArray {
                    calls.forEach { call ->
                        add(
                            buildJsonObject {
                                put("id", callIds[call.callId] ?: call.callId)
                                put("type", "function")
                                put(
                                    "function",
                                    buildJsonObject {
                                        put("name", toolName(call))
                                        put("arguments", call.rawArguments.ifBlank { "{}" })
                                    },
                                )
                            },
                        )
                    }
                },
            )
        }
    }
}

private fun JsonElement.isEmptyValue(): Boolean = this is JsonNull || (this is JsonArray && isEmpty()) || (this is JsonObject && isEmpty())

private fun toolMessage(
    result: ToolResult,
    callId: String,
): JsonObject =
    buildJsonObject {
        put("role", "tool")
        put("tool_call_id", callId)
        put("content", result.result + result.imageNotes())
    }

/** Tool messages are text only, so the model is told what it doesn't get. */
private fun ToolResult.imageNotes(): String =
    when {
        images.isNotEmpty() ->
            images.joinToString(separator = "") {
                "\nAn image of type ${it.mimeType} was not attached because the model doesn't support images in function results."
            }
        imageCount > 0 -> "\n$imageCount image(s) returned by the function are not available."
        else -> ""
    }
