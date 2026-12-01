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
import com.example.appfunctions.agent.domain.tools.ToolRegistry
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.DroppedParameter
import com.example.appfunctions.agent.llm.core.FinishReason
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.core.LlmStreamEvent
import com.example.appfunctions.agent.llm.core.ProviderOrigin
import com.example.appfunctions.agent.llm.core.TokenUsage
import com.example.appfunctions.agent.llm.security.Redactor
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

private val REASONING_KEYS = listOf("reasoning_content", "reasoning")

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

internal fun String?.toFinishReason(): FinishReason =
    when (this) {
        "stop" -> FinishReason.STOP
        "tool_calls", "function_call" -> FinishReason.TOOL_CALLS
        "length" -> FinishReason.LENGTH
        "content_filter" -> FinishReason.CONTENT_FILTER
        else -> FinishReason.OTHER
    }

internal fun JsonObject.toTokenUsage(): TokenUsage? {
    val usage = this["usage"] as? JsonObject ?: return null
    return TokenUsage(
        promptTokens = (usage["prompt_tokens"] as? JsonPrimitive)?.intOrNull,
        completionTokens = (usage["completion_tokens"] as? JsonPrimitive)?.intOrNull,
        totalTokens = (usage["total_tokens"] as? JsonPrimitive)?.intOrNull,
    )
}

/**
 * Fills what servers leave out or send in another shape: `content` as an array of text parts becomes a
 * string, and tool calls with a missing, blank or repeated id get a unique one. The result is what is
 * kept as the provider's own message, so a verbatim replay agrees with the tool results saved for it.
 */
internal fun normalizeAssistantMessage(message: JsonObject): JsonObject {
    val content = message["content"]
    val calls = message["tool_calls"] as? JsonArray
    if (content !is JsonArray && calls == null) return message
    val normalized = message.toMutableMap()
    if (content is JsonArray) {
        val text =
            content.mapNotNull { part ->
                when (part) {
                    is JsonPrimitive -> part.contentOrNull
                    is JsonObject -> part.string("text")
                    else -> null
                }
            }.joinToString("")
        normalized["content"] = if (text.isEmpty()) JsonNull else JsonPrimitive(text)
    }
    if (calls != null) {
        val used = mutableSetOf<String>()
        normalized["tool_calls"] =
            JsonArray(
                calls.mapIndexed { index, element ->
                    val call = element as? JsonObject ?: return@mapIndexed element
                    val given = call.string("id")?.takeIf { it.isNotBlank() }
                    val id =
                        given?.takeIf {
                            used.add(
                                it,
                            )
                        } ?: generateSequence(index) { it + calls.size }.map { "call_$it" }.first { used.add(it) }
                    JsonObject(call + ("id" to JsonPrimitive(id)))
                },
            )
    }
    return JsonObject(normalized)
}

/** Turns an assistant message (as the server sent it, or as assembled from a stream) into the neutral turn. */
internal fun parseAssistantMessage(
    rawMessage: JsonObject,
    model: String,
    profileId: String,
    registry: ToolRegistry,
): ConversationItem.AssistantTurn {
    val message = normalizeAssistantMessage(rawMessage)
    val parts = mutableListOf<AssistantPart>()
    REASONING_KEYS.firstNotNullOfOrNull { message.string(it)?.takeIf(String::isNotEmpty) }
        ?.let { parts += AssistantPart.Reasoning(it) }
    message.string("content")?.takeIf { it.isNotEmpty() }?.let { parts += AssistantPart.Text(it) }
    (message["tool_calls"] as? JsonArray)?.forEach { element ->
        val call = element.jsonObject
        val function = call["function"] as? JsonObject ?: return@forEach
        val name = function.string("name") ?: return@forEach
        val arguments =
            when (val raw = function["arguments"]) {
                is JsonPrimitive -> raw.contentOrNull.orEmpty()
                null, JsonNull -> ""
                else -> raw.toString()
            }
        val tool = registry.resolve(name)
        parts +=
            AssistantPart.ToolCall(
                callId = call.string("id").orEmpty(),
                wireName = name,
                rawArguments = arguments,
                packageName = tool?.ref?.packageName,
                functionId = tool?.ref?.functionId,
            )
    }
    return ConversationItem.AssistantTurn(
        parts = parts,
        origin = ProviderOrigin(LlmProviderName.OPENAI_COMPATIBLE, model, message, profileId),
    )
}

internal fun parseChatCompletion(
    body: JsonObject,
    model: String,
    profileId: String,
    registry: ToolRegistry,
    dropped: List<DroppedParameter>,
): LlmResponse {
    val choice =
        (body["choices"] as? JsonArray)?.firstOrNull()?.jsonObject
            ?: return LlmResponse.Failure(LlmError.MalformedResponse("The response has no choices"))
    val message =
        choice["message"] as? JsonObject
            ?: return LlmResponse.Failure(LlmError.MalformedResponse("The response choice has no message"))
    return LlmResponse.Success(
        turn = parseAssistantMessage(message, model, profileId, registry),
        finishReason = choice.string("finish_reason").toFinishReason(),
        usage = body.toTokenUsage(),
        warnings = dropped,
    )
}

/** Collects the chunks of one streamed completion into the message a non-streamed call would return. */
internal class StreamAccumulator {
    private val text = StringBuilder()
    private val reasoning = StringBuilder()
    private var reasoningKey = REASONING_KEYS.first()
    private val calls = sortedMapOf<Int, PendingCall>()
    var finishReason: String? = null
        private set
    var usage: TokenUsage? = null
        private set

    private class PendingCall {
        var id: String? = null
        var name: String? = null
        val arguments = StringBuilder()
    }

    /** The events a chunk carries, in order. */
    fun accept(chunk: JsonObject): List<LlmStreamEvent> {
        chunk.toTokenUsage()?.let { usage = it }
        val choice = (chunk["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return emptyList()
        choice.string("finish_reason")?.let { finishReason = it }
        val delta = choice["delta"] as? JsonObject ?: return emptyList()
        return buildList {
            delta.string("content")?.takeIf { it.isNotEmpty() }?.let {
                text.append(it)
                add(LlmStreamEvent.TextDelta(it))
            }
            for (key in REASONING_KEYS) {
                delta.string(key)?.takeIf { it.isNotEmpty() }?.let {
                    reasoningKey = key
                    reasoning.append(it)
                    add(LlmStreamEvent.ReasoningDelta(it))
                }
            }
            (delta["tool_calls"] as? JsonArray)?.forEach { element ->
                val fragment = element.jsonObject
                val index = (fragment["index"] as? JsonPrimitive)?.intOrNull ?: calls.size
                val call = calls.getOrPut(index) { PendingCall() }
                val function = fragment["function"] as? JsonObject
                fragment.string("id")?.let { call.id = it }
                function?.string("name")?.let { call.name = it }
                val argumentsFragment = function?.string("arguments").orEmpty()
                call.arguments.append(argumentsFragment)
                add(
                    LlmStreamEvent.ToolCallDelta(
                        index = index,
                        callId = call.id,
                        name = call.name,
                        argumentsFragment = argumentsFragment,
                    ),
                )
            }
        }
    }

    fun assembledMessage(): JsonObject =
        buildJsonObject {
            put("role", "assistant")
            put("content", if (text.isEmpty()) JsonNull else JsonPrimitive(text.toString()))
            if (reasoning.isNotEmpty()) put(reasoningKey, reasoning.toString())
            if (calls.isNotEmpty()) {
                put(
                    "tool_calls",
                    buildJsonArray {
                        calls.values.forEach { call ->
                            add(
                                buildJsonObject {
                                    put("id", call.id.orEmpty())
                                    put("type", "function")
                                    put(
                                        "function",
                                        buildJsonObject {
                                            put("name", call.name.orEmpty())
                                            put("arguments", call.arguments.toString())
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

/** The provider's own error text from a JSON error body, or [body] itself. */
internal fun errorDetail(
    body: String,
    json: Json,
): String = Redactor.Default.redactText(rawErrorDetail(body, json))

private fun rawErrorDetail(
    body: String,
    json: Json,
): String =
    try {
        val element: JsonElement = json.parseToJsonElement(body)
        val error = (element as? JsonObject)?.get("error")
        when (error) {
            is JsonObject -> error.string("message")
            is JsonPrimitive -> error.contentOrNull
            else -> null
        } ?: body.take(MAX_ERROR_BODY)
    } catch (e: SerializationException) {
        body.take(MAX_ERROR_BODY)
    }

private const val MAX_ERROR_BODY = 500
