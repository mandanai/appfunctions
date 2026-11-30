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

import com.example.appfunctions.agent.domain.tools.ToolNamingPolicy

/** A capability that a provider either offers, with [detail], or explicitly lacks, with a reason. */
sealed interface Support<out T> {
    data class Supported<out T>(val detail: T) : Support<T>

    data class Unsupported(val reason: String) : Support<Nothing>
}

val SUPPORTED: Support<Unit> = Support.Supported(Unit)

val Support<*>.isSupported: Boolean get() = this is Support.Supported<*>

enum class ReasoningEffort(val wireValue: String) {
    MINIMAL("minimal"),
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high"),
}

enum class GenerationParameter {
    TEMPERATURE,
    TOP_P,
    MAX_OUTPUT_TOKENS,
    REASONING_EFFORT,
    SERVICE_TIER,
    PARALLEL_TOOL_CALLS,
    STREAM_USAGE,
}

/** How a provider names its output limit on the wire, and the largest value it accepts if known. */
data class OutputLimit(
    val wireName: String,
    val maxValue: Int? = null,
)

/**
 * What a provider can do with one model. A parameter missing here must not be sent, even when the
 * shared configuration sets it.
 */
data class ProviderCapabilities(
    val toolCalling: Support<Unit>,
    val multipleToolCalls: Support<Unit>,
    val parallelToolCalls: Support<Unit>,
    val streaming: Support<Unit>,
    val reasoningEffort: Support<Set<ReasoningEffort>>,
    val modelDiscovery: Support<Unit>,
    val outputLimit: Support<OutputLimit>,
    val imagesInToolResults: Support<Set<String>>,
    val toolNaming: ToolNamingPolicy,
    val strictToolSchemas: Support<Unit>,
    val generationParameters: Set<GenerationParameter> = emptySet(),
    val contextWindowTokens: Int? = null,
) {
    fun supports(parameter: GenerationParameter): Boolean =
        when (parameter) {
            GenerationParameter.REASONING_EFFORT -> reasoningEffort.isSupported
            GenerationParameter.MAX_OUTPUT_TOKENS -> outputLimit.isSupported
            else -> parameter in generationParameters
        }
}
