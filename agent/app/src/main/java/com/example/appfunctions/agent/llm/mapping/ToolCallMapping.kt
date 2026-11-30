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
package com.example.appfunctions.agent.llm.mapping

import com.example.appfunctions.agent.domain.LlmResponsePart
import com.example.appfunctions.agent.domain.ToolOutput
import com.example.appfunctions.agent.domain.toArgumentsMap
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ToolResult
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

private val argumentsJson = Json { isLenient = true }

/** Parses [rawArguments]; a blank string means a call without arguments. */
internal fun parseToolArguments(rawArguments: String): Result<JsonObject> {
    if (rawArguments.isBlank()) return Result.success(JsonObject(emptyMap()))
    return try {
        val element = argumentsJson.parseToJsonElement(rawArguments)
        (element as? JsonObject)?.let { Result.success(it) }
            ?: Result.failure(IllegalArgumentException("arguments are not a JSON object"))
    } catch (e: SerializationException) {
        Result.failure(IllegalArgumentException("arguments are not valid JSON: ${e.message}"))
    }
}

/** The part the orchestrator executes for this call. */
fun AssistantPart.ToolCall.toLlmResponsePart(): LlmResponsePart {
    val functionId = functionId
    val packageName = packageName
    if (functionId == null || packageName == null) {
        return LlmResponsePart.UnknownToolCall(name = wireName, callId = callId)
    }
    val arguments = parseToolArguments(rawArguments)
    return arguments.fold(
        onSuccess = {
            LlmResponsePart.ToolCall(
                packageName = packageName,
                functionId = functionId,
                arguments = it.toArgumentsMap(),
                callId = callId,
            )
        },
        onFailure = {
            LlmResponsePart.InvalidToolCallArguments(
                name = wireName,
                callId = callId,
                reason = it.message ?: "invalid arguments",
            )
        },
    )
}

/** Pairs each [outputs] entry with the wire name the model used for its call. */
fun List<ToolOutput>.toToolResults(calls: List<AssistantPart.ToolCall>): List<ToolResult> {
    val wireNames = calls.associate { it.callId to it.wireName }
    return map { output ->
        ToolResult(
            callId = output.callId,
            wireName = wireNames[output.callId] ?: output.functionId,
            functionId = output.functionId,
            result = output.result,
            imageCount = output.images.size,
            status = output.status,
            reason = output.reason,
            images = output.images,
            durationMillis = output.durationMillis,
        )
    }
}
