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
import com.example.appfunctions.agent.data.SettingsRepository
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsSettings
import com.example.appfunctions.agent.domain.execution.AgentLoopLimits
import com.example.appfunctions.agent.domain.policy.AppFunctionDataPolicy
import com.example.appfunctions.agent.domain.tools.ConfirmationRules
import com.example.appfunctions.agent.domain.tools.ToolExposureMode
import com.example.appfunctions.agent.domain.tools.ToolExposureSettings
import com.example.appfunctions.agent.domain.tools.ToolPolicy
import com.example.appfunctions.agent.domain.tools.ToolPolicySettings
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.llm.gemini.live.GeminiLiveVoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

class FakeSettingsRepository : SettingsRepository {
    private val _serviceTier = MutableStateFlow(ServiceTier.STANDARD)
    override val serviceTier: Flow<ServiceTier> = _serviceTier

    private val _geminiLiveVoice = MutableStateFlow(GeminiLiveVoice.DEFAULT)
    override val geminiLiveVoice: Flow<GeminiLiveVoice> = _geminiLiveVoice

    private val _pinnedApps = MutableStateFlow<Set<String>>(emptySet())
    override val pinnedApps: Flow<Set<String>> = _pinnedApps

    override suspend fun setServiceTier(tier: ServiceTier) {
        _serviceTier.value = tier
    }

    override suspend fun setGeminiLiveVoice(voice: GeminiLiveVoice) {
        _geminiLiveVoice.value = voice
    }

    /** The limits "shipped" with the fake; tests set this to exercise the floor the person can't go below. */
    var bundledPolicy: AppFunctionDataPolicy = AppFunctionDataPolicy.OPEN

    private val _userDataPolicy = MutableStateFlow(AppFunctionDataPolicy.OPEN)
    override val userDataPolicy: Flow<AppFunctionDataPolicy> = _userDataPolicy
    override val dataPolicy: Flow<AppFunctionDataPolicy> = _userDataPolicy.map { bundledPolicy.stricterWith(it) }

    override suspend fun bundledDataPolicy(): AppFunctionDataPolicy = bundledPolicy

    override suspend fun setUserDataPolicy(policy: AppFunctionDataPolicy) {
        _userDataPolicy.value = policy
    }

    private val _geminiImagePromptsAllowed = MutableStateFlow(false)
    override val geminiImagePromptsAllowed: Flow<Boolean> = _geminiImagePromptsAllowed

    override suspend fun setGeminiImagePromptsAllowed(allowed: Boolean) {
        _geminiImagePromptsAllowed.value = allowed
    }

    private val _progressiveToolDisclosure = MutableStateFlow(true)
    override val progressiveToolDisclosure: Flow<Boolean> = _progressiveToolDisclosure

    override suspend fun setProgressiveToolDisclosure(enabled: Boolean) {
        _progressiveToolDisclosure.value = enabled
    }

    override suspend fun setAppPinned(
        packageName: String,
        pinned: Boolean,
    ) {
        if (pinned) {
            _pinnedApps.value += packageName
        } else {
            _pinnedApps.value -= packageName
        }
    }

    private val _disconnectedApps = MutableStateFlow<Set<String>>(emptySet())
    override val disconnectedApps: Flow<Set<String>> = _disconnectedApps

    override suspend fun setAppConnected(
        packageName: String,
        connected: Boolean,
    ) {
        if (connected) {
            _disconnectedApps.value -= packageName
        } else {
            _disconnectedApps.value += packageName
        }
    }

    private val _toolExposure = MutableStateFlow(ToolExposureSettings())
    override val toolExposure: Flow<ToolExposureSettings> = _toolExposure

    override suspend fun setToolExposureMode(mode: ToolExposureMode) {
        _toolExposure.value = _toolExposure.value.copy(mode = mode)
    }

    override suspend fun setPackageAllowed(
        packageName: String,
        allowed: Boolean,
    ) {
        val current = _toolExposure.value
        _toolExposure.value =
            current.copy(allowedPackages = if (allowed) current.allowedPackages + packageName else current.allowedPackages - packageName)
    }

    override suspend fun setFunctionHidden(
        function: ToolRef,
        hidden: Boolean,
    ) {
        val current = _toolExposure.value
        _toolExposure.value =
            current.copy(hiddenFunctions = if (hidden) current.hiddenFunctions + function else current.hiddenFunctions - function)
    }

    private val _toolPolicies = MutableStateFlow(ToolPolicySettings())
    override val toolPolicies: Flow<ToolPolicySettings> = _toolPolicies

    override suspend fun setToolPolicy(
        function: ToolRef,
        policy: ToolPolicy,
    ) {
        val current = _toolPolicies.value
        _toolPolicies.value = current.copy(overrides = current.overrides + (function to policy))
    }

    override suspend fun clearToolPolicy(function: ToolRef) {
        val current = _toolPolicies.value
        _toolPolicies.value = current.copy(overrides = current.overrides - function)
    }

    override suspend fun setToolAlwaysAllowed(
        function: ToolRef,
        allowed: Boolean,
    ) {
        val current = _toolPolicies.value
        _toolPolicies.value =
            current.copy(alwaysAllowed = if (allowed) current.alwaysAllowed + function else current.alwaysAllowed - function)
    }

    private val _confirmationRules = MutableStateFlow(ConfirmationRules())
    override val confirmationRules: Flow<ConfirmationRules> = _confirmationRules

    override suspend fun setConfirmationRules(rules: ConfirmationRules) {
        _confirmationRules.value = rules
    }

    private val _agentLoopLimits = MutableStateFlow(AgentLoopLimits())
    override val agentLoopLimits: Flow<AgentLoopLimits> = _agentLoopLimits

    override suspend fun setAgentLoopLimits(limits: AgentLoopLimits) {
        _agentLoopLimits.value = limits.validated()
    }

    private val _diagnosticsSettings = MutableStateFlow(DiagnosticsSettings())
    override val diagnosticsSettings: Flow<DiagnosticsSettings> = _diagnosticsSettings

    override suspend fun setDiagnosticsSettings(settings: DiagnosticsSettings) {
        _diagnosticsSettings.value = settings.validated()
    }
}
