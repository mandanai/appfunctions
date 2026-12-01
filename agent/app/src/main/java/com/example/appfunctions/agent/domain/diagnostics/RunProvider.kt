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
package com.example.appfunctions.agent.domain.diagnostics

import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.destinationLabel
import com.example.appfunctions.agent.llm.core.ProviderCapabilities
import com.example.appfunctions.agent.llm.core.isSupported
import com.example.appfunctions.agent.llm.security.Redactor

/** The names of what a provider can do for a model, from a closed set, for the diagnostics screen to label. */
object CapabilityFlags {
    fun from(capabilities: ProviderCapabilities): List<String> =
        listOfNotNull(
            "TOOL_CALLING".takeIf { capabilities.toolCalling.isSupported },
            "MULTIPLE_TOOL_CALLS".takeIf { capabilities.multipleToolCalls.isSupported },
            "PARALLEL_TOOL_CALLS".takeIf { capabilities.parallelToolCalls.isSupported },
            "STREAMING".takeIf { capabilities.streaming.isSupported },
            "MODEL_DISCOVERY".takeIf { capabilities.modelDiscovery.isSupported },
            "STRICT_TOOL_SCHEMAS".takeIf { capabilities.strictToolSchemas.isSupported },
            "REASONING_EFFORT".takeIf { capabilities.reasoningEffort.isSupported },
            "OUTPUT_LIMIT".takeIf { capabilities.outputLimit.isSupported },
            "IMAGES_IN_TOOL_RESULTS".takeIf { capabilities.imagesInToolResults.isSupported },
        )
}

/** What a run was meant to use when no provider could be built from [profile], so only its destination is known. */
fun runProviderOf(
    profile: ProviderProfile,
    model: String?,
): RunProvider = RunProvider(profile.providerType.name, model, Redactor.Default.redactText(profile.destinationLabel), emptyList())

/** What a run used, with the endpoint run through the redactor once more in case a profile held something it should not. */
fun runProviderOf(
    configuration: ProviderConfiguration,
    model: String?,
    capabilities: ProviderCapabilities?,
): RunProvider =
    RunProvider(
        providerType = configuration.providerType.name,
        modelId = model,
        endpoint = Redactor.Default.redactText(configuration.diagnosticEndpoint),
        capabilities = capabilities?.let(CapabilityFlags::from).orEmpty(),
    )
