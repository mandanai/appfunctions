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
import com.example.appfunctions.agent.security.TransportPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ProviderProfileUpgradeTest {
    private val dev = TransportPolicy(cleartextAvailable = true)
    private val release = TransportPolicy(cleartextAvailable = false)

    private val local =
        ProviderProfile(
            id = "local",
            displayName = "Local",
            providerType = LlmProviderName.OPENAI_COMPATIBLE,
            baseUrl = "http://localhost:11434/v1",
        )

    @Test
    fun `a keyless profile on a server other than OpenAI becomes explicit no authentication`() {
        val upgraded = ProviderProfileUpgrade.apply(local, hasCredential = false, policy = release)
        assertEquals(AuthHeader.None, upgraded.authHeader)
    }

    @Test
    fun `a profile that expects a credential keeps its authentication`() {
        val withRef = local.copy(credentialRef = CredentialRef("local"))
        assertSame(withRef, ProviderProfileUpgrade.withExplicitNoAuth(withRef, hasCredential = false))
        assertSame(local, ProviderProfileUpgrade.withExplicitNoAuth(local, hasCredential = true))
    }

    @Test
    fun `an OpenAI profile without a key is left to fail validation`() {
        val openAi = local.copy(baseUrl = ProviderProfile.OPENAI_BASE_URL)
        assertSame(openAi, ProviderProfileUpgrade.withExplicitNoAuth(openAi, hasCredential = false))
    }

    @Test
    fun `gemini profiles are never touched`() {
        val gemini = ProviderProfile.defaultGemini()
        assertSame(gemini, ProviderProfileUpgrade.apply(gemini, hasCredential = false, policy = dev))
    }

    @Test
    fun `loopback http opts in to cleartext only where the build allows it`() {
        assertEquals(true, ProviderProfileUpgrade.withCleartextOptIn(local, dev).allowCleartextHttp)
        assertSame(local, ProviderProfileUpgrade.withCleartextOptIn(local, release))
    }

    @Test
    fun `an https or non loopback profile does not opt in to cleartext`() {
        val https = local.copy(baseUrl = "https://localhost:11434/v1")
        val remote = local.copy(baseUrl = "http://example.com/v1")
        assertSame(https, ProviderProfileUpgrade.withCleartextOptIn(https, dev))
        assertSame(remote, ProviderProfileUpgrade.withCleartextOptIn(remote, dev))
    }
}
