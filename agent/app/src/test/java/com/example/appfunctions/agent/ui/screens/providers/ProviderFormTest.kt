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
package com.example.appfunctions.agent.ui.screens.providers

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.llm.configuration.AuthHeader
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderTimeouts
import com.example.appfunctions.agent.llm.configuration.ReasoningEffortSetting
import com.example.appfunctions.agent.llm.configuration.TokenLimitParameter
import com.example.appfunctions.agent.llm.configuration.ToolCallingMode
import com.example.appfunctions.agent.llm.configuration.ToolCallingSettings
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProviderFormTest {
    private val openAi =
        ProviderProfile(
            id = "p1",
            displayName = "Server",
            providerType = LlmProviderName.OPENAI_COMPATIBLE,
            baseUrl = "https://example.com/v1",
        )
    private val gemini = ProviderProfile.defaultGemini()

    @Test
    fun aFullyConfiguredProfile_roundTripsThroughTheForm() {
        val profile =
            openAi.copy(
                modelId = "m",
                authHeader = AuthHeader.Named("api-key"),
                reasoningEffort = ReasoningEffortSetting.HIGH,
                temperature = 0.2,
                topP = 0.9,
                maxOutputTokens = 512,
                tokenLimitParameter = TokenLimitParameter.MAX_COMPLETION_TOKENS,
                contextWindowHint = 128_000,
                timeouts = ProviderTimeouts(connectMillis = 5_000, readMillis = 60_000, requestMillis = 120_000),
                streaming = true,
                toolCalling = ToolCallingSettings(ToolCallingMode.DISABLED, parallelToolCalls = false),
                customHeaders = linkedMapOf("X-Org" to "acme", "X-Team" to "a: b"),
                extraBody = buildJsonObject { put("top_k", 40) },
            )

        val parsed = profile.toForm().toProfile(profile)

        assertEquals(emptySet<FormField>(), parsed.errors)
        assertEquals(profile, parsed.profile)
    }

    @Test
    fun aDefaultProfile_roundTripsWithItsDefaults() {
        assertEquals(openAi, openAi.toForm().toProfile(openAi).profile)
        assertEquals(gemini, gemini.toForm().toProfile(gemini).profile)
    }

    @Test
    fun blankOptionalNumbers_becomeNullAndBlankTimeoutsTheDefaults() {
        val form = openAi.toForm().copy(temperature = " ", topP = "", maxOutputTokens = "", contextWindow = "", readTimeoutSeconds = "")

        val profile = form.toProfile(openAi).profile

        assertNull(profile.temperature)
        assertNull(profile.maxOutputTokens)
        assertNull(profile.contextWindowHint)
        assertEquals(ProviderTimeouts.DEFAULT_READ_MILLIS, profile.timeouts.readMillis)
    }

    @Test
    fun textThatIsNotANumber_isReportedPerField() {
        val form =
            openAi.toForm().copy(
                temperature = "warm",
                topP = "1,5",
                maxOutputTokens = "10.5",
                contextWindow = "lots",
                connectTimeoutSeconds = "x",
                requestTimeoutSeconds = "99999999999",
            )

        val parsed = form.toProfile(openAi)

        assertEquals(
            setOf(
                FormField.TEMPERATURE,
                FormField.TOP_P,
                FormField.MAX_OUTPUT_TOKENS,
                FormField.CONTEXT_WINDOW,
                FormField.CONNECT_TIMEOUT,
                FormField.REQUEST_TIMEOUT,
            ),
            parsed.errors,
        )
        assertEquals(ProviderTimeouts.DEFAULT_CONNECT_MILLIS, parsed.profile.timeouts.connectMillis)
    }

    @Test
    fun aNegativeNumberParsesSoTheValidatorCanRejectIt() {
        val parsed = openAi.toForm().copy(maxOutputTokens = "-5", connectTimeoutSeconds = "0").toProfile(openAi)

        assertEquals(emptySet<FormField>(), parsed.errors)
        assertEquals(-5, parsed.profile.maxOutputTokens)
        assertEquals(0L, parsed.profile.timeouts.connectMillis)
    }

    @Test
    fun customHeaders_areParsedOnePerLineSplittingAtTheFirstColon() {
        val form = openAi.toForm().copy(customHeaders = "X-Org: acme\n\n  X-Url :https://a.example:8080 \n")

        val parsed = form.toProfile(openAi)

        assertEquals(mapOf("X-Org" to "acme", "X-Url" to "https://a.example:8080"), parsed.profile.customHeaders)
        assertEquals(emptySet<FormField>(), parsed.errors)
    }

    @Test
    fun aHeaderLineWithoutAName_isAnError() {
        assertEquals(setOf(FormField.CUSTOM_HEADERS), openAi.toForm().copy(customHeaders = "no colon here").toProfile(openAi).errors)
        assertEquals(setOf(FormField.CUSTOM_HEADERS), openAi.toForm().copy(customHeaders = ": value").toProfile(openAi).errors)
    }

    @Test
    fun extraBody_mustBeAJsonObject() {
        assertEquals(
            40,
            openAi.toForm().copy(extraBody = """{"top_k": 40}""").toProfile(openAi).profile.extraBody?.get("top_k")?.toString()?.toInt(),
        )
        assertEquals(setOf(FormField.EXTRA_BODY), openAi.toForm().copy(extraBody = "[1, 2]").toProfile(openAi).errors)
        assertEquals(setOf(FormField.EXTRA_BODY), openAi.toForm().copy(extraBody = "{ not json").toProfile(openAi).errors)
        assertNull(openAi.toForm().copy(extraBody = "  ").toProfile(openAi).profile.extraBody)
        assertEquals(emptySet<FormField>(), openAi.toForm().copy(extraBody = "  ").toProfile(openAi).errors)
    }

    @Test
    fun geminiOnlyTakesTheFieldsItUses() {
        val form =
            gemini.toForm().copy(
                displayName = " Work ",
                modelId = " gemini-pro-latest ",
                contextWindow = "1000000",
                toolCallingEnabled = false,
                // None of these apply to Gemini, so they must not reach the profile.
                baseUrl = "https://evil.example",
                temperature = "1.5",
                streaming = true,
                customHeaders = "X: y",
                extraBody = """{"a":1}""",
            )

        val profile = form.toProfile(gemini).profile

        assertEquals("Work", profile.displayName)
        assertEquals("gemini-pro-latest", profile.modelId)
        assertEquals(1_000_000, profile.contextWindowHint)
        assertEquals(ToolCallingMode.DISABLED, profile.toolCalling.mode)
        assertNull(profile.baseUrl)
        assertNull(profile.temperature)
        assertEquals(false, profile.streaming)
        assertEquals(emptyMap<String, String>(), profile.customHeaders)
        assertNull(profile.extraBody)
    }

    @Test
    fun theBuiltInProfileKeepsItsIdAndCredentialReference() {
        val profile = gemini.toForm().copy(displayName = "Renamed").toProfile(gemini).profile

        assertEquals(gemini.id, profile.id)
        assertEquals(gemini.credentialRef, profile.credentialRef)
    }

    @Test
    fun everyAuthStyle_roundTripsThroughTheForm() {
        listOf(AuthHeader.Bearer, AuthHeader.None, AuthHeader.Named("api-key"), AuthHeader.Custom("x-token", "Token ")).forEach { auth ->
            val profile = openAi.copy(authHeader = auth)
            assertEquals(profile, profile.toForm().toProfile(profile).profile)
        }
    }

    @Test
    fun cleartextAndToolChoiceSettings_roundTripThroughTheForm() {
        val profile = openAi.copy(allowCleartextHttp = true, toolCalling = ToolCallingSettings(sendToolChoice = false))
        val form = profile.toForm()
        assertEquals(true, form.allowCleartextHttp)
        assertEquals(false, form.sendToolChoice)
        assertEquals(profile, form.toProfile(profile).profile)
    }

    @Test
    fun toolBudgetAndStrictSchemas_roundTripThroughTheForm() {
        val profile = openAi.copy(toolCalling = ToolCallingSettings(maxTools = 12, maxToolMetadataChars = 20_000, strictSchemas = true))

        val parsed = profile.toForm().toProfile(profile)

        assertEquals(emptySet<FormField>(), parsed.errors)
        assertEquals(profile, parsed.profile)
    }

    @Test
    fun blankToolLimits_becomeTheDefaultsAndTextThatIsNotANumberIsReported() {
        val blank = openAi.toForm().copy(maxTools = " ", maxToolMetadataChars = "").toProfile(openAi)
        val invalid = openAi.toForm().copy(maxTools = "many", maxToolMetadataChars = "1e5").toProfile(openAi)

        assertEquals(ToolCallingSettings(), blank.profile.toolCalling)
        assertEquals(emptySet<FormField>(), blank.errors)
        assertEquals(setOf(FormField.MAX_TOOLS, FormField.MAX_TOOL_METADATA_CHARS), invalid.errors)
    }

    @Test
    fun aGeminiProfile_takesTheToolBudgetButNeverStrictSchemas() {
        val form = gemini.toForm().copy(maxTools = "10", maxToolMetadataChars = "5000", strictToolSchemas = true)

        val toolCalling = form.toProfile(gemini).profile.toolCalling

        assertEquals(10, toolCalling.maxTools)
        assertEquals(5_000, toolCalling.maxToolMetadataChars)
        assertEquals(false, toolCalling.strictSchemas)
    }
}
