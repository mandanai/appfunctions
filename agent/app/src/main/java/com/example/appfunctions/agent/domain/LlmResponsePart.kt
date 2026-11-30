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

/** Represents a specific component of a model's output turn. */
sealed class LlmResponsePart {
    data class Text(val text: String) : LlmResponsePart()

    data class ToolCall(
        val packageName: String,
        val functionId: String,
        val arguments: Map<String, Any?>,
        val callId: String,
    ) : LlmResponsePart()

    data class Thought(val thought: String) : LlmResponsePart()

    /**
     * The model called a function that was not declared in the request's tools (for example a
     * function it saw earlier in the conversation but that is not loaded in this turn).
     *
     * @property name The function name as reported by the model.
     * @property callId The ID of the call, used to send back a result.
     */
    data class UnknownToolCall(
        val name: String,
        val callId: String,
    ) : LlmResponsePart()

    /** The model called a declared function with arguments that are not a JSON object. */
    data class InvalidToolCallArguments(
        val name: String,
        val callId: String,
        val reason: String,
    ) : LlmResponsePart()
}
