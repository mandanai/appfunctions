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
package com.example.appfunctions.agent.domain.appfunction

import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionPackageMetadata
import com.example.appfunctions.agent.data.AgentInternalTools
import com.example.appfunctions.agent.data.AppFunctionCatalogRepository
import com.example.appfunctions.agent.data.SettingsRepository
import com.example.appfunctions.agent.domain.policy.AppFunctionDataPolicy
import com.example.appfunctions.agent.domain.tools.ToolExposurePolicy
import com.example.appfunctions.agent.domain.tools.ToolExposureSettings
import com.example.appfunctions.agent.domain.tools.toToolRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/**
 * Filter parameters for [GetAppFunctionsUseCase].
 *
 * Nullable filter fields (`null`) indicate that the corresponding filter should not be applied.
 *
 * @property progressiveToolDisclosure If true, app functions are not returned directly. Instead,
 *   the internal tools are returned together with the tool discovery tools
 *   ([AgentInternalTools.EXPAND_TOOL_DESCRIPTION], [AgentInternalTools.EXPAND_FUNCTION_DECLARATIONS])
 *   built for the matching apps, so the model can load app functions on demand.
 * @property exposedOnly If true, only the functions the model may be offered are returned: those
 *   the tool exposure settings allow, of apps that are connected to the agent.
 * @property allowImageGeneration If false, the image tool is left out even where a Gemini key exists, because its
 *   prompt would go to Gemini rather than the provider the conversation uses.
 */
data class GetAppFunctionsParams(
    val targetPackageNames: Set<String>? = null,
    val isEnabled: Boolean? = null,
    val isConnected: Boolean? = null,
    val includeInternalTools: Boolean = true,
    val progressiveToolDisclosure: Boolean = false,
    val exposedOnly: Boolean = false,
    val allowImageGeneration: Boolean = true,
)

/**
 * Use case to observe available AppFunctions grouped by package metadata with optional filters. The
 * functions come from [AppFunctionCatalogRepository], so a call doesn't query the device again.
 */
class GetAppFunctionsUseCase
    @Inject
    constructor(
        private val catalog: AppFunctionCatalogRepository,
        private val settingsRepository: SettingsRepository,
        private val agentInternalTools: AgentInternalTools,
    ) {
        /**
         * Executes the use case.
         *
         * @param params Optional [GetAppFunctionsParams] filters to apply.
         * @return A Flow emitting a map of [AppFunctionPackageMetadata] to their matching
         *   [AppFunctionMetadata] list, whenever that map changes.
         */
        operator fun invoke(
            params: GetAppFunctionsParams = GetAppFunctionsParams(),
        ): Flow<Map<AppFunctionPackageMetadata, List<AppFunctionMetadata>>> {
            val disconnectedApps =
                if (params.isConnected == null && !params.exposedOnly) flowOf(emptySet()) else settingsRepository.disconnectedApps
            val exposure = if (params.exposedOnly) settingsRepository.toolExposure else flowOf(ToolExposureSettings())
            val dataPolicy = if (params.exposedOnly) settingsRepository.dataPolicy else flowOf(AppFunctionDataPolicy.OPEN)
            return combine(catalog.snapshots, disconnectedApps, exposure, dataPolicy) { snapshot, disconnected, exposureSettings, limits ->
                val policy = if (params.exposedOnly) ToolExposurePolicy(exposureSettings, disconnected, limits) else ToolExposurePolicy.OPEN
                snapshot.functions.filter { function ->
                    (params.targetPackageNames == null || function.packageName in params.targetPackageNames) &&
                        (params.isConnected == null || (function.packageName !in disconnected) == params.isConnected) &&
                        (params.isEnabled == null || snapshot.isEnabled(function) == params.isEnabled) &&
                        policy.permits(function.toToolRef())
                }
            }.map { externalFunctions ->
                val internalFunctions =
                    getInternalFunctions(params, params.allowImageGeneration && agentInternalTools.isImageGenerationAvailable())
                val external =
                    externalFunctions
                        .sortedByDescending { it.id.startsWith(it.packageName) }
                        .distinctBy { it.packageName to it.id }
                if (params.progressiveToolDisclosure) {
                    val discoveryTools =
                        agentInternalTools.buildToolDiscoveryTools(
                            external.groupBy(AppFunctionMetadata::packageMetadata),
                        )
                    (internalFunctions + discoveryTools).groupBy(AppFunctionMetadata::packageMetadata)
                } else {
                    (external + internalFunctions).groupBy(AppFunctionMetadata::packageMetadata)
                }
            }.distinctUntilChanged()
        }

        private fun getInternalFunctions(
            params: GetAppFunctionsParams,
            includeImageGeneration: Boolean,
        ): List<AppFunctionMetadata> {
            if (!params.includeInternalTools || params.isConnected == false) {
                return emptyList()
            }
            return agentInternalTools
                .getInternalToolsMetadata(includeImageGeneration)
                .filter { (metadata, state) ->
                    val matchesPackage =
                        params.targetPackageNames == null ||
                            metadata.packageName in params.targetPackageNames
                    val matchesEnabled =
                        params.isEnabled == null || state.isEnabled == params.isEnabled
                    matchesPackage && matchesEnabled
                }
                .map { it.first }
        }
    }
