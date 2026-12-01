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
package com.example.appfunctions.agent.ui.screens.agentdemo

import com.example.appfunctions.agent.data.ServiceTier
import com.example.appfunctions.agent.domain.execution.AgentLoopLimits
import com.example.appfunctions.agent.domain.providers.ProviderProfileItem
import com.example.appfunctions.agent.domain.tools.ConfirmationRules
import com.example.appfunctions.agent.llm.gemini.live.GeminiLiveVoice

/** UI State for the Settings screen. */
data class SettingsUiState(
    val serviceTier: ServiceTier = ServiceTier.STANDARD,
    val progressiveToolDisclosure: Boolean = true,
    val geminiImagePromptsAllowed: Boolean = false,
    val geminiLiveVoice: GeminiLiveVoice = GeminiLiveVoice.DEFAULT,
    val providers: List<ProviderProfileItem> = emptyList(),
    /** Profiles whose connection is being checked right now. */
    val checkingProviders: Set<String> = emptySet(),
    val agentLoopLimits: AgentLoopLimits = AgentLoopLimits(),
    val confirmationRules: ConfirmationRules = ConfirmationRules(),
)
