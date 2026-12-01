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
package com.example.appfunctions.agent.domain.policy

import com.example.appfunctions.agent.data.SettingsRepository
import com.example.appfunctions.agent.domain.appfunction.GetAppFunctionsParams
import com.example.appfunctions.agent.domain.appfunction.GetAppFunctionsUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** What the model may be told about one app, with the strictest the developers shipped as the floor. */
data class AppDataRow(
    val packageName: String,
    val metadata: MetadataLevel,
    val results: ResultLevel,
    val metadataFloor: MetadataLevel,
    val resultsFloor: ResultLevel,
)

/** One of the agent's own tools; [lockedOff] means the developers switched it off and it can't be turned on here. */
data class InternalToolRow(
    val functionId: String,
    val enabled: Boolean,
    val lockedOff: Boolean,
)

data class DataSharingState(
    val apps: List<AppDataRow> = emptyList(),
    val internalTools: List<InternalToolRow> = emptyList(),
)

/** Shows the limits on what AppFunctions data reaches the model, and lets the person add to them, never relax what was shipped. */
class ManageDataSharingPolicyUseCase
    @Inject
    constructor(
        private val settings: SettingsRepository,
        private val getAppFunctions: GetAppFunctionsUseCase,
    ) {
        fun observe(): Flow<DataSharingState> =
            combine(
                settings.dataPolicy,
                getAppFunctions(GetAppFunctionsParams(includeInternalTools = false)).map { apps ->
                    apps.keys.map { it.packageName }.sorted()
                },
            ) { effective, packages ->
                val shipped = settings.bundledDataPolicy()
                DataSharingState(
                    apps =
                        packages.map { packageName ->
                            val rule = effective.ruleFor(packageName, "")
                            val floor = shipped.ruleFor(packageName, "")
                            AppDataRow(packageName, rule.metadata, rule.results, floor.metadata, floor.results)
                        },
                    internalTools =
                        INTERNAL_TOOLS.map { id ->
                            InternalToolRow(
                                id,
                                enabled = id !in effective.disabledInternalTools,
                                lockedOff = id in shipped.disabledInternalTools,
                            )
                        },
                )
            }

        suspend fun setMetadata(
            packageName: String,
            level: MetadataLevel,
        ) {
            val floor = settings.bundledDataPolicy().ruleFor(packageName, "").metadata
            edit { user -> user.withPackageRule(packageName) { it.copy(metadata = maxOf(level, floor)) } }
        }

        suspend fun setResults(
            packageName: String,
            level: ResultLevel,
        ) {
            val floor = settings.bundledDataPolicy().ruleFor(packageName, "").results
            edit { user -> user.withPackageRule(packageName) { it.copy(results = maxOf(level, floor)) } }
        }

        suspend fun setInternalToolEnabled(
            functionId: String,
            enabled: Boolean,
        ) {
            edit { user ->
                val disabled = user.disabledInternalTools
                user.copy(disabledInternalTools = if (enabled) disabled - functionId else disabled + functionId)
            }
        }

        private suspend fun edit(change: (AppFunctionDataPolicy) -> AppFunctionDataPolicy) {
            settings.setUserDataPolicy(change(settings.userDataPolicy.first()))
        }

        private fun AppFunctionDataPolicy.withPackageRule(
            packageName: String,
            change: (DataRule) -> DataRule,
        ) = copy(packages = packages + (packageName to change(packages[packageName] ?: DataRule())))

        companion object {
            /** The agent's own tools, by the ids `AgentInternalTools` declares them under. */
            val INTERNAL_TOOLS = listOf("getCurrentLocation", "geocodeAddress", "generateImage")
        }
    }
