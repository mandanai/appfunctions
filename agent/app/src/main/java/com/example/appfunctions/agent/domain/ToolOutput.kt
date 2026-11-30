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
package com.example.appfunctions.agent.domain

/** The new input of a Gemini Interactions request: a user message or the results of tool calls. */
sealed class LlmInput {
    /** Represents a new message from the user. */
    data class UserMessage(val text: String) : LlmInput()

    /** Represents the results of tool executions to be sent back to the LLM. */
    data class ToolResponse(val outputs: List<ToolOutput>) : LlmInput()
}

/**
 * Represents the result of a tool execution to be sent back to the LLM.
 *
 * @property images Images the tool returned, for the model to see together with [result].
 */
data class ToolOutput(
    val functionId: String,
    val callId: String,
    val result: String,
    val images: List<ToolOutputImage> = emptyList(),
)

/**
 * An image returned by a tool.
 *
 * @property mimeType The MIME type of [data], e.g. `image/png`.
 * @property data The encoded image.
 */
class ToolOutputImage(
    val mimeType: String,
    val data: ByteArray,
) {
    override fun equals(other: Any?): Boolean = other is ToolOutputImage && mimeType == other.mimeType && data.contentEquals(other.data)

    override fun hashCode(): Int = 31 * mimeType.hashCode() + data.contentHashCode()

    override fun toString(): String = "ToolOutputImage(mimeType=$mimeType, size=${data.size})"
}
