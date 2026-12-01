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
package com.example.appfunctions.agent.data

import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsSettings
import com.example.appfunctions.agent.domain.execution.AgentLoopLimits
import com.example.appfunctions.agent.domain.policy.AppFunctionDataPolicy
import com.example.appfunctions.agent.domain.tools.ConfirmationRules
import com.example.appfunctions.agent.domain.tools.ToolExposureMode
import com.example.appfunctions.agent.domain.tools.ToolExposurePolicy
import com.example.appfunctions.agent.domain.tools.ToolExposureSettings
import com.example.appfunctions.agent.domain.tools.ToolPolicy
import com.example.appfunctions.agent.domain.tools.ToolPolicySettings
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.llm.gemini.live.GeminiLiveVoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** Repository to manage user settings; provider profiles and credentials live in their own repositories. */
interface SettingsRepository {
    /** Flow of the service tier requested for LLM API calls. */
    val serviceTier: Flow<ServiceTier>

    /** Sets the service tier requested for LLM API calls. */
    suspend fun setServiceTier(tier: ServiceTier)

    /**
     * Flow of whether progressive disclosure is enabled for tool selection. When enabled, the model
     * first sees one-line app descriptions and expands app and function details on demand.
     */
    val progressiveToolDisclosure: Flow<Boolean>

    /** Sets whether progressive disclosure is enabled for tool selection. */
    suspend fun setProgressiveToolDisclosure(enabled: Boolean)

    /**
     * Whether image prompts may be sent to Google Gemini from a conversation that uses another
     * provider. Off by default: the image tool is then offered only on Gemini conversations.
     */
    val geminiImagePromptsAllowed: Flow<Boolean>

    suspend fun setGeminiImagePromptsAllowed(allowed: Boolean)

    /** The limits on what AppFunctions data reaches the model that are in force: the shipped ones with the person's own added. */
    val dataPolicy: Flow<AppFunctionDataPolicy>

    /** Only the limits the person added; the shipped ones can be neither read nor changed through this. */
    val userDataPolicy: Flow<AppFunctionDataPolicy>

    /** The limits shipped with the agent, which [setUserDataPolicy] can add to but never relax. */
    suspend fun bundledDataPolicy(): AppFunctionDataPolicy

    suspend fun setUserDataPolicy(policy: AppFunctionDataPolicy)

    /** Flow of the prebuilt voice selected for Gemini Live sessions. */
    val geminiLiveVoice: Flow<GeminiLiveVoice>

    /** Sets the prebuilt voice selected for Gemini Live sessions. */
    suspend fun setGeminiLiveVoice(voice: GeminiLiveVoice)

    /** Flow of pinned app package names. */
    val pinnedApps: Flow<Set<String>>

    /** Sets the pin status of an app. */
    suspend fun setAppPinned(
        packageName: String,
        pinned: Boolean,
    )

    /** Flow of disconnected app package names. */
    val disconnectedApps: Flow<Set<String>>

    /** Sets the connection status of an app. */
    suspend fun setAppConnected(
        packageName: String,
        connected: Boolean,
    )

    /** Flow of which functions the model may be offered. */
    val toolExposure: Flow<ToolExposureSettings>

    suspend fun setToolExposureMode(mode: ToolExposureMode)

    /** Adds [packageName] to or removes it from the packages offered in allowlist mode. */
    suspend fun setPackageAllowed(
        packageName: String,
        allowed: Boolean,
    )

    /** Hides [function] from, or offers it to, the model whatever the mode. */
    suspend fun setFunctionHidden(
        function: ToolRef,
        hidden: Boolean,
    )

    /** Flow of the safeguards of an agent turn. */
    val agentLoopLimits: Flow<AgentLoopLimits>

    /** Sets the safeguards of an agent turn; values outside what is allowed are brought within it. */
    suspend fun setAgentLoopLimits(limits: AgentLoopLimits)

    /** Flow of whether runs are recorded for diagnostics and how long the records are kept. */
    val diagnosticsSettings: Flow<DiagnosticsSettings>

    /** Sets the diagnostics settings; values outside what is allowed are brought within it. */
    suspend fun setDiagnosticsSettings(settings: DiagnosticsSettings)

    /** Flow of how each function the person has classified is treated. */
    val toolPolicies: Flow<ToolPolicySettings>

    /** Classifies [function] explicitly; it wins over any bundled classification until [clearToolPolicy]. */
    suspend fun setToolPolicy(
        function: ToolRef,
        policy: ToolPolicy,
    )

    /** Drops the person's classification of [function], so the bundled one, or none, applies again. */
    suspend fun clearToolPolicy(function: ToolRef)

    /** Stops asking before calls to [function] run when [allowed], whatever its risk; asks again when not. */
    suspend fun setToolAlwaysAllowed(
        function: ToolRef,
        allowed: Boolean,
    )

    /** Flow of which risk categories are asked about before a call runs. */
    val confirmationRules: Flow<ConfirmationRules>

    suspend fun setConfirmationRules(rules: ConfirmationRules)
}

/** The exposure policy as the settings stand now, with the apps disconnected from the agent left out. */
suspend fun SettingsRepository.currentExposurePolicy(): ToolExposurePolicy =
    ToolExposurePolicy(toolExposure.first(), disconnectedApps.first(), dataPolicy.first())
