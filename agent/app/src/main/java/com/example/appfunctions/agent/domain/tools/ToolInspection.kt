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

/** Whether the model can be offered a function, and if not why not. */
sealed interface ToolAvailability {
    data object Exposed : ToolAvailability

    /** The exposure settings or the profile's budget keep it from the model. */
    data class Excluded(val reason: ExclusionReason) : ToolAvailability

    /** The function can't be offered at all, because its metadata can't be turned into a tool; [summary] says where. */
    data class Rejected(val summary: String) : ToolAvailability

    /** The system has the function turned off. */
    data object SystemDisabled : ToolAvailability
}

sealed interface StrictStatus {
    /** The provider isn't asked for strict schemas. */
    data object NotRequested : StrictStatus

    data object Eligible : StrictStatus

    data class Ineligible(val reason: String) : StrictStatus
}

/**
 * One function as the model would be offered it, whether or not it is. [declarationJson], [alias] and
 * [sizeChars] describe it in the provider dialect of the profile being previewed.
 */
data class InspectedFunction(
    val ref: ToolRef,
    val description: String,
    val availability: ToolAvailability,
    val isHidden: Boolean,
    val alias: String? = null,
    val declarationJson: String? = null,
    val sizeChars: Int? = null,
    val warnings: List<String> = emptyList(),
    val strict: StrictStatus = StrictStatus.NotRequested,
    val policy: ToolPolicy = ToolPolicy.DEFAULT,
    val classification: ClassificationSource = ClassificationSource.NONE,
    val needsConfirmation: Boolean = true,
    val askedByRule: Boolean = true,
    val alwaysAllowed: Boolean = false,
    val keyParameters: List<String> = emptyList(),
    /** The tool as declared, for inspecting its parameters and rendering it in any provider's dialect; null if it can't be declared. */
    val declaration: ToolDeclaration? = null,
) {
    val executionMode: ExecutionMode
        get() =
            when {
                isHidden -> ExecutionMode.BLOCK
                needsConfirmation -> ExecutionMode.ASK
                else -> ExecutionMode.ALLOW
            }

    /** Allow only lifts the function's own setting; a rule that asks about its risk applies unless the person always allowed it. */
    val canChooseAllow: Boolean get() = !askedByRule || alwaysAllowed
}

data class InspectedApp(
    val packageName: String,
    val label: String,
    val isConnected: Boolean,
    val isAllowed: Boolean,
    val isAgentTools: Boolean,
    val functions: List<InspectedFunction>,
)

data class InspectedProfile(
    val id: String,
    val name: String,
    val isActive: Boolean,
)

/**
 * Everything the tool exposure screen shows: the settings, every discovered function with its
 * status, and what a request to the previewed profile would carry.
 *
 * @property usage What the declarations that would be offered take up, against [budget].
 * @property wouldFallBackToDiscovery Whether the functions don't all fit and a request would let the model load them on demand.
 */
data class ToolInspection(
    val settings: ToolExposureSettings = ToolExposureSettings(),
    val apps: List<InspectedApp> = emptyList(),
    val profiles: List<InspectedProfile> = emptyList(),
    val selectedProfileId: String? = null,
    val budget: ToolBudget? = null,
    val usage: ToolUsage = ToolUsage(),
    val strictRequested: Boolean = false,
    val toolCallingEnabled: Boolean = true,
    val progressiveToolDisclosure: Boolean = true,
    val wouldFallBackToDiscovery: Boolean = false,
    val refreshedAtMillis: Long = 0,
    val error: String? = null,
    val isLoaded: Boolean = false,
)
