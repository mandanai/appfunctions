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
package com.example.appfunctions.agent.llm.gemini

import com.example.appfunctions.agent.domain.LlmResponsePart
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.TokenUsage

/** What the Gemini Interactions engine made of one response, before it becomes a neutral turn. */
internal sealed class GeminiInteractionResult {
    /** [interactionId] anchors the follow-up request; [parts] are the model's ordered outputs. */
    data class Success(
        val interactionId: String,
        val parts: List<LlmResponsePart>,
        /** The tokens the request used, when the response says. */
        val usage: TokenUsage? = null,
        val httpStatus: Int? = null,
    ) : GeminiInteractionResult()

    data class Error(
        val errorMessage: String,
        val error: LlmError? = null,
        val httpStatus: Int? = null,
    ) : GeminiInteractionResult()
}
