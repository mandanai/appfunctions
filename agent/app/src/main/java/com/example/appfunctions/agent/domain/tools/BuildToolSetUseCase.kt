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
package com.example.appfunctions.agent.domain.tools

import android.util.Log
import androidx.appfunctions.metadata.AppFunctionMetadata
import com.example.appfunctions.agent.data.AgentInternalTools
import javax.inject.Inject

/** Turns discovered functions into the [ToolSet] a request declares. */
class BuildToolSetUseCase
    @Inject
    constructor(
        private val mapper: AppFunctionSchemaMapper,
    ) {
        fun build(
            tools: List<AppFunctionMetadata>,
            policy: ToolNamingPolicy,
        ): ToolSet {
            val (candidates, rejected) = map(tools)
            return ToolSet(ToolRegistry.build(candidates, policy, rejected))
        }

        /** Adds [tools] declared mid-turn; tools already in [toolSet] keep their names. */
        fun append(
            toolSet: ToolSet,
            tools: List<AppFunctionMetadata>,
        ): ToolSet {
            val (candidates, rejected) = map(tools)
            return toolSet.copy(registry = toolSet.registry.append(candidates).withRejected(rejected))
        }

        private fun map(tools: List<AppFunctionMetadata>): Pair<List<ToolCandidate>, List<RejectedTool>> {
            val candidates = mutableListOf<ToolCandidate>()
            val rejected = mutableListOf<RejectedTool>()
            for (tool in tools) {
                when (val mapping = mapper.map(tool, kindOf(tool))) {
                    is ToolMapping.Mapped -> candidates += mapping.candidate
                    is ToolMapping.Rejected -> {
                        Log.w(TAG, "Not exposing ${tool.packageName}/${tool.id}: ${mapping.rejection.reason} at ${mapping.rejection.path}")
                        rejected += mapping.rejection
                    }
                }
            }
            return candidates to rejected
        }

        private fun kindOf(tool: AppFunctionMetadata): ToolKind =
            when {
                AgentInternalTools.isToolDiscoveryTool(tool) -> ToolKind.DISCOVERY
                tool.packageName == AgentInternalTools.INTERNAL_TOOL_PACKAGE -> ToolKind.INTERNAL
                else -> ToolKind.APP_FUNCTION
            }

        private companion object {
            const val TAG = "BuildToolSetUseCase"
        }
    }
