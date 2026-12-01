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

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.ServiceTier
import com.example.appfunctions.agent.domain.providers.ConnectionTestSummary
import com.example.appfunctions.agent.domain.providers.DiagnosticScope
import com.example.appfunctions.agent.domain.providers.ProfileStatus
import com.example.appfunctions.agent.domain.providers.ProviderProfileItem
import com.example.appfunctions.agent.domain.providers.TestOutcome
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.gemini.live.GeminiLiveVoice

private val previewGemini = ProviderProfile.defaultGemini()
private val previewLocal =
    ProviderProfile(
        id = "local",
        displayName = "Local Ollama",
        providerType = LlmProviderName.OPENAI_COMPATIBLE,
        baseUrl = "http://10.0.2.2:11434/v1",
        modelId = "llama3.2",
    )

@Composable
private fun SettingsWithProviders(providers: List<ProviderProfileItem>) {
    SettingsScreenContent(
        serviceTier = ServiceTier.STANDARD,
        onServiceTierSelected = {
            // no-op
        },
        progressiveToolDisclosure = true,
        onProgressiveToolDisclosureChange = {
            // no-op
        },
        geminiLiveVoice = GeminiLiveVoice.DEFAULT,
        onGeminiLiveVoiceSelected = {
            // no-op
        },
        onOpenLicenses = {
            // no-op
        },
        onNavigateToConnectedApps = {
            // no-op
        },
        providers = providers,
    )
}

/** Screenshot test for [SettingsScreen] with a single, ready built-in provider. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun SettingsScreenScreenshotPreview() {
    SettingsWithProviders(listOf(ProviderProfileItem(previewGemini, ProfileStatus.READY, isActive = true)))
}

/** Screenshot test for the provider list of [SettingsScreen] with profiles in every status. */
@PreviewTest
@Preview(showBackground = true)
@Composable
fun SettingsScreenProvidersScreenshotPreview() {
    SettingsWithProviders(
        listOf(
            ProviderProfileItem(previewGemini, ProfileStatus.CREDENTIAL_MISSING, isActive = false),
            ProviderProfileItem(
                previewLocal,
                ProfileStatus.READY,
                isActive = true,
                lastTest = ConnectionTestSummary(TestOutcome.PASSED, DiagnosticScope.FULL, completedAtMillis = 0),
            ),
            ProviderProfileItem(
                previewLocal.copy(id = "slow", displayName = "Gateway", modelId = "gpt-x"),
                ProfileStatus.READY,
                isActive = false,
                lastTest = ConnectionTestSummary(TestOutcome.WARNING, DiagnosticScope.CHECK, completedAtMillis = 0),
            ),
            ProviderProfileItem(
                previewLocal.copy(id = "broken", displayName = "Staging server", baseUrl = "http://example.com/v1", modelId = null),
                ProfileStatus.INCOMPLETE,
                isActive = false,
                lastTest = ConnectionTestSummary(TestOutcome.FAILED, DiagnosticScope.CHECK, completedAtMillis = 0),
            ),
        ),
    )
}
