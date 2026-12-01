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

import com.example.appfunctions.agent.data.BundledToolPolicySource
import com.example.appfunctions.agent.data.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/** The one place the execution policy is assembled, so what runs and what the inspector shows always agree. */
class ObserveToolPolicyResolverUseCase
    @Inject
    constructor(
        private val settingsRepository: SettingsRepository,
        private val bundled: BundledToolPolicySource,
    ) {
        operator fun invoke(): Flow<ToolPolicyResolver> =
            combine(
                settingsRepository.toolPolicies,
                settingsRepository.confirmationRules,
                flow { emit(bundled.policies()) },
            ) { overrides, rules, shipped -> ToolPolicyResolver(overrides, shipped, rules) }

        suspend fun current(): ToolPolicyResolver = invoke().first()

        /** Read live, so an always-allow given during a turn applies to the turn's next call. */
        suspend fun isAlwaysAllowed(ref: ToolRef): Boolean = ref in settingsRepository.toolPolicies.first().alwaysAllowed
    }
