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
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ProviderProfileSerializationTest {
    @Test
    fun secret_toStringNeverShowsTheValue() {
        val secret = Secret("sk-very-secret")
        assertFalse(secret.toString().contains("sk-very-secret"))
        assertFalse("$secret".contains("sk-very-secret"))
        assertEquals("sk-very-secret", secret.reveal())
    }

    @Test
    fun profile_roundTripsAllFields() {
        val profile =
            ProviderProfile(
                id = "p1",
                displayName = "Server",
                providerType = LlmProviderName.OPENAI_COMPATIBLE,
                baseUrl = "https://example.com/v1",
                modelId = "m",
                credentialRef = CredentialRef("p1"),
                authHeader = AuthHeader.Named("api-key"),
                reasoningEffort = ReasoningEffortSetting.HIGH,
                temperature = 0.2,
                topP = 0.9,
                maxOutputTokens = 512,
                tokenLimitParameter = TokenLimitParameter.MAX_COMPLETION_TOKENS,
                contextWindowHint = 128_000,
                contextBudgetTokens = 64_000,
                timeouts = ProviderTimeouts(1, 2, 3),
                streaming = true,
                toolCalling = ToolCallingSettings(ToolCallingMode.DISABLED, parallelToolCalls = false),
                customHeaders = mapOf("X-Org" to "acme"),
                extraBody = buildJsonObject { put("top_k", 40) },
            )
        val json = ProviderProfileJson.encodeToString(profile)
        assertEquals(profile, ProviderProfileJson.decodeFromString<ProviderProfile>(json))
    }

    @Test
    fun profile_decodesRowsWrittenWithoutNewerFieldsAndWithUnknownOnes() {
        val old = """{"id":"p1","displayName":"Old","providerType":"GEMINI","futureField":1}"""
        val decoded = ProviderProfileJson.decodeFromString<ProviderProfile>(old)
        assertEquals(ProviderProfile(id = "p1", displayName = "Old", providerType = LlmProviderName.GEMINI), decoded)
    }

    @Test
    fun profile_hasNoPlaceForASecret() {
        val json = ProviderProfileJson.encodeToString(ProviderProfile.defaultGemini())
        assertFalse(json.contains("apiKey", ignoreCase = true))
    }

    @Test
    fun authHeaderStyles_andNewSettings_roundTrip() {
        listOf(AuthHeader.Bearer, AuthHeader.None, AuthHeader.Named("api-key"), AuthHeader.Custom("x-token", "Token ")).forEach { auth ->
            val profile =
                ProviderProfile(
                    id = "p1",
                    displayName = "Server",
                    providerType = LlmProviderName.OPENAI_COMPATIBLE,
                    authHeader = auth,
                    allowCleartextHttp = true,
                    toolCalling = ToolCallingSettings(sendToolChoice = false),
                )
            val json = ProviderProfileJson.encodeToString(profile)
            assertEquals(profile, ProviderProfileJson.decodeFromString<ProviderProfile>(json))
        }
    }

    @Test
    fun profilesSavedBeforeThoseSettingsDecodeWithSafeDefaults() {
        val old =
            """{"id":"p1","displayName":"Old","providerType":"OPENAI_COMPATIBLE","authHeader":{"type":"named","headerName":"api-key"},"toolCalling":{"mode":"AUTO"}}"""
        val decoded = ProviderProfileJson.decodeFromString<ProviderProfile>(old)
        assertEquals(AuthHeader.Named("api-key"), decoded.authHeader)
        assertEquals(false, decoded.allowCleartextHttp)
        assertEquals(true, decoded.toolCalling.sendToolChoice)
    }

    @Test
    fun toolCalling_decodesRowsWrittenBeforeTheToolBudgetExisted() {
        val old =
            """{"id":"p1","displayName":"Old","providerType":"OPENAI_COMPATIBLE",""" +
                """"toolCalling":{"mode":"DISABLED","sendToolChoice":false}}"""

        val decoded = ProviderProfileJson.decodeFromString<ProviderProfile>(old)

        assertEquals(
            ToolCallingSettings(mode = ToolCallingMode.DISABLED, sendToolChoice = false),
            decoded.toolCalling,
        )
        assertEquals(ToolCallingSettings.DEFAULT_MAX_TOOLS, decoded.toolCalling.maxTools)
        assertEquals(ToolCallingSettings.DEFAULT_MAX_TOOL_METADATA_CHARS, decoded.toolCalling.maxToolMetadataChars)
        assertFalse(decoded.toolCalling.strictSchemas)
    }

    @Test
    fun toolBudgetAndStrictSchemas_roundTrip() {
        val profile =
            ProviderProfile(
                id = "p1",
                displayName = "Server",
                providerType = LlmProviderName.OPENAI_COMPATIBLE,
                toolCalling = ToolCallingSettings(maxTools = 12, maxToolMetadataChars = 20_000, strictSchemas = true),
            )

        assertEquals(profile, ProviderProfileJson.decodeFromString<ProviderProfile>(ProviderProfileJson.encodeToString(profile)))
    }
}
