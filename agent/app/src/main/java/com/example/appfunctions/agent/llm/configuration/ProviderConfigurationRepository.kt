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
package com.example.appfunctions.agent.llm.configuration

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.SettingsRepository
import com.example.appfunctions.agent.security.BaseUrlValidator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** The configuration of each provider, or null while the provider isn't usable yet. */
interface ProviderConfigurationRepository {
    fun configuration(type: LlmProviderName): Flow<ProviderConfiguration?>

    /** Emits again whenever any provider's configuration changes. */
    fun allConfigurations(): Flow<Map<LlmProviderName, ProviderConfiguration>>
}

@Singleton
class SettingsProviderConfigurationRepository
    @Inject
    constructor(
        private val settingsRepository: SettingsRepository,
    ) : ProviderConfigurationRepository {
        override fun configuration(type: LlmProviderName): Flow<ProviderConfiguration?> =
            when (type) {
                LlmProviderName.GEMINI ->
                    settingsRepository.geminiApiKey.map { key ->
                        key?.takeIf { it.isNotBlank() }?.let { ProviderConfiguration.Gemini(it) }
                    }
                LlmProviderName.OPENAI_COMPATIBLE ->
                    settingsRepository.openAiSettings.map { it.toConfiguration() }
            }

        override fun allConfigurations(): Flow<Map<LlmProviderName, ProviderConfiguration>> =
            combine(LlmProviderName.entries.map { type -> configuration(type).map { type to it } }) { pairs ->
                pairs.mapNotNull { (type, configuration) -> configuration?.let { type to it } }.toMap()
            }.distinctUntilChanged()

        private fun OpenAiSettings.toConfiguration(): ProviderConfiguration.OpenAiCompatible? {
            val valid = BaseUrlValidator.validate(baseUrl) as? BaseUrlValidator.Result.Valid ?: return null
            val key = apiKey?.takeIf { it.isNotBlank() }
            if (key == null && valid.host == OpenAiSettings.OPENAI_HOST) return null
            return ProviderConfiguration.OpenAiCompatible(
                baseUrl = valid.normalizedUrl,
                apiKey = key,
                defaultModel = defaultModel?.takeIf { it.isNotBlank() },
            )
        }
    }
