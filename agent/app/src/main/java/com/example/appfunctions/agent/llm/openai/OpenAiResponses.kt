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
 * string, tool calls without a function name are dropped, and the rest with a missing, blank or repeated
 * id get a unique one. The result is what is kept as the provider's own message, so a verbatim replay
 * agrees with the calls and tool results saved for it.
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
        val named = calls.filterIsInstance<JsonObject>().filter { hasFunctionName(it) }
        if (named.isEmpty()) {
            normalized.remove("tool_calls")
        } else {
            val used = mutableSetOf<String>()
            normalized["tool_calls"] =
                JsonArray(
                    named.mapIndexed { index, call ->
                        val given = call.string("id")?.takeIf { it.isNotBlank() }
                        val id =
                            given?.takeIf { used.add(it) }
                                ?: generateSequence(index) { it + named.size }.map { "call_$it" }.first { used.add(it) }
                        JsonObject(call + ("id" to JsonPrimitive(id)))
                    },
                )
        }
    }
    return JsonObject(normalized)
}

private fun hasFunctionName(call: JsonObject): Boolean = ((call["function"] as? JsonObject)?.string("name"))?.isNotBlank() == true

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

/** A stream that can't be turned into a reliable message; the response is discarded rather than guessed at. */
internal class MalformedStreamException(message: String) : Exception(message)

/** Collects the chunks of one streamed completion into the message a non-streamed call would return. */
internal class StreamAccumulator {
    private val text = StringBuilder()
    private val reasoning = StringBuilder()
    private var reasoningKey = REASONING_KEYS.first()
    private val calls = mutableListOf<PendingCall>()
    var finishReason: String? = null
        private set
    var usage: TokenUsage? = null
        private set

    private class PendingCall(val index: Int, val wireIndex: Int?) {
        var id: String? = null
        var name: String? = null
        val arguments = StringBuilder()
    }

    /** The events a chunk carries, in order. Throws [MalformedStreamException] when a tool call fragment can't be placed. */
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
                val fragment = element as? JsonObject ?: throw MalformedStreamException("A tool call fragment is not an object")
                val function = fragment["function"] as? JsonObject
                val id = fragment.string("id")?.takeIf { it.isNotEmpty() }
                val name = function?.string("name")?.takeIf { it.isNotEmpty() }
                val call = resolveCall((fragment["index"] as? JsonPrimitive)?.intOrNull, id, name != null)
                id?.let { call.id = it }
                name?.let { call.name = it }
                val argumentsFragment = function?.string("arguments").orEmpty()
                call.arguments.append(argumentsFragment)
                add(
                    LlmStreamEvent.ToolCallDelta(
                        index = call.index,
                        callId = call.id,
                        name = call.name,
                        argumentsFragment = argumentsFragment,
                    ),
                )
            }
        }
    }

    /**
     * Places a fragment on a call. An id finds its call wherever it is; without one the wire index (or,
     * lacking that, the latest call) does. Some local servers put parallel calls on the same index, so a
     * new id with a name starts another call, but a bare arguments fragment under a different id is
     * ambiguous and fails.
     */
    private fun resolveCall(
        wireIndex: Int?,
        id: String?,
        hasName: Boolean,
    ): PendingCall {
        if (id != null) calls.firstOrNull { it.id == id }?.let { return it }
        if (wireIndex == null) return calls.lastOrNull()?.takeIf { id == null } ?: newCall(null)
        val existing = calls.lastOrNull { it.wireIndex == wireIndex } ?: return newCall(wireIndex)
        val existingId = existing.id
        return when {
            id == null || existingId == null || id == existingId -> existing
            hasName -> newCall(wireIndex)
            else -> throw MalformedStreamException("A tool call fragment carries an id that belongs to no call at its index")
        }
    }

    private fun newCall(wireIndex: Int?): PendingCall {
        val index = wireIndex?.takeIf { wanted -> calls.none { it.index == wanted } } ?: ((calls.maxOfOrNull { it.index } ?: -1) + 1)
        return PendingCall(index, wireIndex).also { calls += it }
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
                        calls.forEach { call ->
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
