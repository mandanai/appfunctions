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

import com.example.appfunctions.agent.data.ServiceTier
import com.example.appfunctions.agent.domain.tools.ToolSet

/**
 * Generation settings the caller explicitly chose. A null field is never sent, and a set field is
 * still dropped when the model's [ProviderCapabilities] don't support it.
 */
data class GenerationOptions(
    val temperature: Double? = null,
    val topP: Double? = null,
    val maxOutputTokens: Int? = null,
    val reasoningEffort: ReasoningEffort? = null,
    val serviceTier: ServiceTier? = null,
    val parallelToolCalls: Boolean? = null,
)

data class LlmRequest(
    val model: String,
    val systemInstruction: String,
    val conversation: List<ConversationItem>,
    val toolSet: ToolSet = ToolSet.NONE,
    val options: GenerationOptions = GenerationOptions(),
    /** Largest size, in characters, a stateless provider may send; it leaves out the oldest exchanges to stay within it. */
    val maxContextChars: Int? = null,
)
