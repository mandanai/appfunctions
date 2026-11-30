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
import com.example.appfunctions.agent.security.BaseUrlValidator
import com.example.appfunctions.agent.security.TransportPolicy
import java.net.URI

/** Brings a profile saved before explicit auth and cleartext opt-in existed up to the current rules, without changing what it did. */
object ProviderProfileUpgrade {
    fun apply(
        profile: ProviderProfile,
        hasCredential: Boolean,
        policy: TransportPolicy,
    ): ProviderProfile = withCleartextOptIn(withExplicitNoAuth(profile, hasCredential), policy)

    /** A profile that never had a credential and doesn't talk to OpenAI was sending none, so say so. */
    fun withExplicitNoAuth(
        profile: ProviderProfile,
        hasCredential: Boolean,
    ): ProviderProfile {
        val keyless =
            profile.providerType == LlmProviderName.OPENAI_COMPATIBLE &&
                profile.credentialRef == null &&
                !hasCredential &&
                profile.authHeader != AuthHeader.None &&
                hostOf(profile.baseUrl) != ProviderProfile.OPENAI_HOST
        return if (keyless) profile.copy(authHeader = AuthHeader.None) else profile
    }

    /** A loopback `http://` profile only worked because cleartext was always on; where the build allows it, opt in. */
    fun withCleartextOptIn(
        profile: ProviderProfile,
        policy: TransportPolicy,
    ): ProviderProfile {
        val applicable =
            policy.cleartextAvailable && !profile.allowCleartextHttp && profile.providerType == LlmProviderName.OPENAI_COMPATIBLE
        if (!applicable) return profile
        val url = profile.baseUrl?.trim().orEmpty()
        val loopbackHttp = url.startsWith("http://", ignoreCase = true) && hostOf(url) in BaseUrlValidator.CLEARTEXT_HOSTS
        return if (loopbackHttp) profile.copy(allowCleartextHttp = true) else profile
    }

    private fun hostOf(url: String?): String? = runCatching { URI(url.orEmpty().trim()).host?.lowercase() }.getOrNull()
}
