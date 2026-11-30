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

import com.example.appfunctions.agent.llm.core.DroppedParameter
import com.example.appfunctions.agent.llm.core.GenerationOptions
import com.example.appfunctions.agent.llm.core.GenerationParameter
import com.example.appfunctions.agent.llm.core.ProviderCapabilities
import com.example.appfunctions.agent.llm.core.Support

/** The options a provider may put on the wire, and what had to be left out. */
data class RestrictedOptions(
    val options: GenerationOptions,
    val dropped: List<DroppedParameter>,
)

/** Keeps only the options [capabilities] supports; each provider builds its wire request from the result. */
fun GenerationOptions.restrictTo(capabilities: ProviderCapabilities): RestrictedOptions {
    val dropped = mutableListOf<DroppedParameter>()

    fun <T : Any> keep(
        parameter: GenerationParameter,
        value: T?,
        reason: String = "not supported by this model",
        transform: (T) -> T? = { it },
    ): T? {
        if (value == null) return null
        if (!capabilities.supports(parameter)) {
            dropped += DroppedParameter(parameter, reason)
            return null
        }
        val transformed = transform(value)
        if (transformed == null) dropped += DroppedParameter(parameter, "value not accepted by this model")
        return transformed
    }

    val effortSupport = capabilities.reasoningEffort
    val limit = (capabilities.outputLimit as? Support.Supported)?.detail
    val restricted =
        GenerationOptions(
            temperature = keep(GenerationParameter.TEMPERATURE, temperature),
            topP = keep(GenerationParameter.TOP_P, topP),
            maxOutputTokens =
                keep(GenerationParameter.MAX_OUTPUT_TOKENS, maxOutputTokens) { requested ->
                    limit?.maxValue?.let { minOf(requested, it) } ?: requested
                },
            reasoningEffort =
                keep(
                    GenerationParameter.REASONING_EFFORT,
                    reasoningEffort,
                    reason = (effortSupport as? Support.Unsupported)?.reason ?: "not supported by this model",
                ) { requested ->
                    requested.takeIf { effortSupport is Support.Supported && it in effortSupport.detail }
                },
            serviceTier = keep(GenerationParameter.SERVICE_TIER, serviceTier),
            parallelToolCalls =
                keep(
                    GenerationParameter.PARALLEL_TOOL_CALLS,
                    parallelToolCalls,
                    reason = (capabilities.parallelToolCalls as? Support.Unsupported)?.reason ?: "not supported by this model",
                ),
        )
    return RestrictedOptions(restricted, dropped)
}
