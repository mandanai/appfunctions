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

/**
 * A [ProviderProfile] resolved for use: validated, with its credential loaded. Runtime only; the
 * credential is a [Secret], so printing a configuration never reveals it.
 */
sealed interface ProviderConfiguration {
    val profile: ProviderProfile
    val apiKey: Secret?
    val providerType: LlmProviderName get() = profile.providerType

    /** The address requests go to, without credentials, query or fragment, safe to show and export. */
    val diagnosticEndpoint: String

    data class Gemini(
        override val profile: ProviderProfile,
        override val apiKey: Secret,
    ) : ProviderConfiguration {
        override val diagnosticEndpoint: String get() = GEMINI_API_ENDPOINT

        private companion object {
            const val GEMINI_API_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta"
        }
    }

    /**
     * [baseUrl] is the validated, normalized form of the profile's URL. [secretHeaders] holds the
     * loaded value of each of the profile's secret headers, by the name the profile gives it.
     */
    data class OpenAiCompatible(
        override val profile: ProviderProfile,
        val baseUrl: String,
        override val apiKey: Secret?,
        val secretHeaders: Map<String, Secret> = emptyMap(),
    ) : ProviderConfiguration {
        override val diagnosticEndpoint: String get() = baseUrl
    }
}
