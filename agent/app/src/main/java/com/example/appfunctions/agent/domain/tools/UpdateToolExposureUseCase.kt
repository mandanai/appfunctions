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

import com.example.appfunctions.agent.data.AppFunctionCatalogRepository
import com.example.appfunctions.agent.data.SettingsRepository
import javax.inject.Inject

/** Changes which functions the model may be offered, and re-reads what the device has. */
class UpdateToolExposureUseCase
    @Inject
    constructor(
        private val settingsRepository: SettingsRepository,
        private val catalog: AppFunctionCatalogRepository,
    ) {
        suspend fun setMode(mode: ToolExposureMode) = settingsRepository.setToolExposureMode(mode)

        suspend fun setPackageAllowed(
            packageName: String,
            allowed: Boolean,
        ) = settingsRepository.setPackageAllowed(packageName, allowed)

        suspend fun setFunctionHidden(
            function: ToolRef,
            hidden: Boolean,
        ) = settingsRepository.setFunctionHidden(function, hidden)

        suspend fun setPolicy(
            function: ToolRef,
            policy: ToolPolicy,
        ) = settingsRepository.setToolPolicy(function, policy.normalized())

        /**
         * Applies an [ExecutionMode] to [function]. Allowing it only lifts the function's own confirmation flag, and nothing is
         * written when it was not set, so a bundled classification is not turned into an override. Asking or blocking it ends an
         * always-allow, and asks by setting the flag only when neither a rule nor the flag already does.
         */
        suspend fun setExecutionMode(
            function: InspectedFunction,
            mode: ExecutionMode,
        ) {
            val ref = function.ref
            val current = function.policy
            when (mode) {
                ExecutionMode.BLOCK -> {
                    setFunctionHidden(ref, hidden = true)
                    if (function.alwaysAllowed) settingsRepository.setToolAlwaysAllowed(ref, false)
                }
                ExecutionMode.ALLOW -> {
                    setFunctionHidden(ref, hidden = false)
                    if (current.requiresConfirmation) setPolicy(ref, current.copy(requiresConfirmation = false))
                }
                ExecutionMode.ASK -> {
                    setFunctionHidden(ref, hidden = false)
                    if (function.alwaysAllowed) settingsRepository.setToolAlwaysAllowed(ref, false)
                    if (!function.askedByRule && !current.requiresConfirmation) setPolicy(ref, current.copy(requiresConfirmation = true))
                }
            }
        }

        /** Drops the person's classification of [function], so the bundled one, or none, applies again. */
        suspend fun clearPolicy(function: ToolRef) = settingsRepository.clearToolPolicy(function)

        suspend fun setConfirmationRules(rules: ConfirmationRules) = settingsRepository.setConfirmationRules(rules)

        /** Returns once the new snapshot is in place. */
        suspend fun refresh() = catalog.refresh()
    }

/** A function that isn't read-only is never run beside others, so a stale parallel flag is dropped. */
private fun ToolPolicy.normalized() = if (risk == RiskCategory.READ_ONLY) this else copy(parallelSafe = false)
