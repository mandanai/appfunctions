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

/**
 * The tools one request declares to the model, named once for it.
 *
 * @property strictEligible The tools sent with strict schemas.
 * @property strictViolations Why a tool that was asked to be strict can't be.
 * @property usage What the declarations take up.
 * @property disclosureFallback Whether the functions were not declared in full because they would not fit the budget.
 */
data class ToolSet(
    val registry: ToolRegistry,
    val strictEligible: Set<ToolRef> = emptySet(),
    val strictViolations: Map<ToolRef, List<ToolWarning>> = emptyMap(),
    val usage: ToolUsage = ToolUsage(),
    val disclosureFallback: Boolean = false,
) {
    val isEmpty: Boolean get() = registry.declarations.isEmpty()

    /** Whether some function was left out because the budget was full. */
    val cutByBudget: Boolean get() = registry.excluded.any { it.reason == ExclusionReason.BUDGET }

    companion object {
        /** Declares nothing, so the naming policy never comes into play. */
        val NONE = ToolSet(ToolRegistry.empty(ToolNamingPolicy.GEMINI))
    }
}
