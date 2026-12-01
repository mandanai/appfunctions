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

import com.example.appfunctions.agent.data.AgentInternalTools
import com.example.appfunctions.agent.domain.policy.AppFunctionDataPolicy
import com.example.appfunctions.agent.domain.policy.MetadataLevel

enum class ToolExposureMode {
    /** Every discovered function of a connected app may be offered to the model. */
    ALL_DISCOVERED,

    /** Only functions of the allowed packages may be offered. */
    ALLOWLIST,
}

/**
 * Which functions the model may be offered; [hiddenFunctions] are left out in either mode. The
 * defaults offer everything, which is how the agent behaved before this was configurable.
 */
data class ToolExposureSettings(
    val mode: ToolExposureMode = ToolExposureMode.ALL_DISCOVERED,
    val allowedPackages: Set<String> = emptySet(),
    val hiddenFunctions: Set<ToolRef> = emptySet(),
)

/**
 * Decides, for the model only, whether a function may be offered. The agent's own tools are always
 * offered. Developers can still inspect and invoke any function by hand.
 */
class ToolExposurePolicy(
    private val settings: ToolExposureSettings = ToolExposureSettings(),
    private val disconnectedPackages: Set<String> = emptySet(),
    val dataPolicy: AppFunctionDataPolicy = AppFunctionDataPolicy.OPEN,
) {
    /** Why [ref] may not be offered, or null if it may. */
    fun denial(ref: ToolRef): ExclusionReason? =
        when {
            ref.packageName == AgentInternalTools.INTERNAL_TOOL_PACKAGE ->
                ExclusionReason.DATA_POLICY.takeIf { ref.functionId in dataPolicy.disabledInternalTools }
            ref.packageName in disconnectedPackages -> ExclusionReason.DISCONNECTED
            settings.mode == ToolExposureMode.ALLOWLIST && ref.packageName !in settings.allowedPackages -> ExclusionReason.NOT_ALLOWLISTED
            ref in settings.hiddenFunctions -> ExclusionReason.HIDDEN
            dataPolicy.ruleFor(ref.packageName, ref.functionId).metadata == MetadataLevel.NONE -> ExclusionReason.DATA_POLICY
            else -> null
        }

    /** How much of [ref]'s metadata the model may be given. */
    fun metadataLevel(ref: ToolRef): MetadataLevel =
        if (ref.packageName == AgentInternalTools.INTERNAL_TOOL_PACKAGE) {
            MetadataLevel.FULL
        } else {
            dataPolicy.ruleFor(ref.packageName, ref.functionId).metadata ?: MetadataLevel.FULL
        }

    fun permits(ref: ToolRef): Boolean = denial(ref) == null

    companion object {
        /** Offers everything. */
        val OPEN = ToolExposurePolicy()
    }
}
