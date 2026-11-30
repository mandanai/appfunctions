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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderProfileValidatorTest {
    private val gemini = ProviderProfile.defaultGemini()
    private val openAi =
        ProviderProfile(
            id = "local",
            displayName = "Local server",
            providerType = LlmProviderName.OPENAI_COMPATIBLE,
            baseUrl = "http://localhost:11434/v1",
        )

    private fun problems(
        profile: ProviderProfile,
        hasCredential: Boolean = true,
        otherNames: List<String> = emptyList(),
    ): List<ProfileProblem> =
        (ProviderProfileValidator.validate(profile, hasCredential, otherNames) as? ProfileValidation.Invalid)?.problems.orEmpty()

    @Test
    fun geminiWithCredential_isValid() {
        assertEquals(ProfileValidation.Valid, ProviderProfileValidator.validate(gemini, hasCredential = true))
    }

    @Test
    fun geminiWithoutCredential_isMissingCredential() {
        assertEquals(listOf(ProfileProblem.MissingCredential), problems(gemini, hasCredential = false))
    }

    @Test
    fun localOpenAiCompatibleWithoutCredentialOrModel_isValid() {
        assertEquals(ProfileValidation.Valid, ProviderProfileValidator.validate(openAi, hasCredential = false))
    }

    @Test
    fun openAiHostWithoutCredential_isMissingCredential() {
        val profile = openAi.copy(baseUrl = ProviderProfile.OPENAI_BASE_URL)
        assertEquals(listOf(ProfileProblem.MissingCredential), problems(profile, hasCredential = false))
    }

    @Test
    fun blankName_isReported() {
        assertEquals(listOf(ProfileProblem.BlankName), problems(openAi.copy(displayName = "  ")))
    }

    @Test
    fun duplicateName_ignoresCaseAndWhitespace() {
        assertEquals(listOf(ProfileProblem.DuplicateName), problems(openAi, otherNames = listOf(" local SERVER ")))
    }

    @Test
    fun invalidBaseUrl_carriesTheUrlProblem() {
        assertEquals(
            listOf(ProfileProblem.BaseUrl(BaseUrlValidator.Problem.CLEARTEXT_NOT_ALLOWED)),
            problems(openAi.copy(baseUrl = "http://example.com/v1")),
        )
        assertEquals(
            listOf(ProfileProblem.BaseUrl(BaseUrlValidator.Problem.BLANK)),
            problems(openAi.copy(baseUrl = null)),
        )
    }

    @Test
    fun geminiIgnoresBaseUrl() {
        assertEquals(ProfileValidation.Valid, ProviderProfileValidator.validate(gemini.copy(baseUrl = "not a url"), hasCredential = true))
    }

    @Test
    fun generationParameters_areRangeChecked() {
        assertEquals(listOf(ProfileProblem.TemperatureOutOfRange), problems(openAi.copy(temperature = 2.5)))
        assertEquals(listOf(ProfileProblem.TemperatureOutOfRange), problems(openAi.copy(temperature = -0.1)))
        assertEquals(listOf(ProfileProblem.TopPOutOfRange), problems(openAi.copy(topP = 0.0)))
        assertEquals(listOf(ProfileProblem.TopPOutOfRange), problems(openAi.copy(topP = 1.5)))
        assertEquals(listOf(ProfileProblem.NonPositiveMaxOutputTokens), problems(openAi.copy(maxOutputTokens = 0)))
        assertEquals(listOf(ProfileProblem.NonPositiveContextWindow), problems(openAi.copy(contextWindowHint = -1)))
        assertEquals(ProfileValidation.Valid, ProviderProfileValidator.validate(openAi.copy(temperature = 0.0, topP = 1.0), false))
    }

    @Test
    fun timeouts_mustBePositiveAndRequestCoversRead() {
        assertEquals(
            listOf(ProfileProblem.NonPositiveTimeout),
            problems(openAi.copy(timeouts = ProviderTimeouts(connectMillis = 0))),
        )
        assertEquals(
            listOf(ProfileProblem.RequestTimeoutBelowReadTimeout),
            problems(openAi.copy(timeouts = ProviderTimeouts(readMillis = 60_000, requestMillis = 30_000))),
        )
    }

    @Test
    fun customHeaders_rejectInvalidAndCredentialCarryingNames() {
        val profile = openAi.copy(customHeaders = mapOf("X-Org" to "a", "x-api-key" to "secret", "Bad Name" to "b", "Cookie" to "c"))
        assertEquals(
            setOf(
                ProfileProblem.ReservedHeaderName("x-api-key"),
                ProfileProblem.InvalidHeaderName("Bad Name"),
                ProfileProblem.ReservedHeaderName("Cookie"),
            ),
            problems(profile).toSet(),
        )
    }

    @Test
    fun namedAuthHeader_mustBeAValidNameNotAlsoACustomHeader() {
        assertEquals(
            listOf(ProfileProblem.InvalidHeaderName("bad name")),
            problems(openAi.copy(authHeader = AuthHeader.Named("bad name"))),
        )
        assertEquals(
            listOf(ProfileProblem.ReservedHeaderName("x-key")),
            problems(openAi.copy(authHeader = AuthHeader.Named("x-key"), customHeaders = mapOf("X-Key" to "v"))),
        )
        assertEquals(
            ProfileValidation.Valid,
            ProviderProfileValidator.validate(openAi.copy(authHeader = AuthHeader.Named("api-key")), false),
        )
    }

    @Test
    fun extraBody_cannotOverrideKeysTheRequestBuilderSets() {
        val body =
            buildJsonObject {
                put("model", "x")
                put("top_k", 40)
                put("stream", true)
            }
        assertEquals(
            listOf(ProfileProblem.ReservedBodyKey("model"), ProfileProblem.ReservedBodyKey("stream")),
            problems(openAi.copy(extraBody = body)),
        )
        assertTrue(problems(openAi.copy(extraBody = buildJsonObject { put("top_k", 40) })).isEmpty())
    }
}
