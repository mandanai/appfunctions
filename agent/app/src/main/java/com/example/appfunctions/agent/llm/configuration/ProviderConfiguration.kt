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

/** Everything needed to reach one provider; the provider objects are built from it. */
sealed interface ProviderConfiguration {
    val providerType: LlmProviderName
    val apiKey: String?

    data class Gemini(override val apiKey: String) : ProviderConfiguration {
        override val providerType: LlmProviderName get() = LlmProviderName.GEMINI
    }

    data class OpenAiCompatible(
        val baseUrl: String,
        override val apiKey: String?,
        val defaultModel: String?,
    ) : ProviderConfiguration {
        override val providerType: LlmProviderName get() = LlmProviderName.OPENAI_COMPATIBLE
    }
}

/** The OpenAI-compatible fields as the user entered them, before validation. */
data class OpenAiSettings(
    val baseUrl: String = DEFAULT_BASE_URL,
    val apiKey: String? = null,
    val defaultModel: String? = null,
) {
    companion object {
        const val DEFAULT_BASE_URL = "https://api.openai.com/v1"
        const val OPENAI_HOST = "api.openai.com"
    }
}
