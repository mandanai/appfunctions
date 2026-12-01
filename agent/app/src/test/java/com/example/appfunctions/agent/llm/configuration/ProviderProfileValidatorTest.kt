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
            authHeader = AuthHeader.None,
            allowCleartextHttp = true,
        )

    private fun validate(
        profile: ProviderProfile,
        hasCredential: Boolean,
        otherNames: List<String> = emptyList(),
    ) = ProviderProfileValidator.validate(profile, hasCredential, otherNames, TransportPolicy(cleartextAvailable = true))

    private fun problems(
        profile: ProviderProfile,
        hasCredential: Boolean = true,
        otherNames: List<String> = emptyList(),
    ): List<ProfileProblem> = (validate(profile, hasCredential, otherNames) as? ProfileValidation.Invalid)?.problems.orEmpty()

    @Test
    fun geminiWithCredential_isValid() {
        assertEquals(ProfileValidation.Valid, validate(gemini, hasCredential = true))
    }

    @Test
    fun geminiWithoutCredential_isMissingCredential() {
        assertEquals(listOf(ProfileProblem.MissingCredential), problems(gemini, hasCredential = false))
    }

    @Test
    fun localOpenAiCompatibleWithoutCredentialOrModel_isValid() {
        assertEquals(ProfileValidation.Valid, validate(openAi, hasCredential = false))
    }

    @Test
    fun openAiHostWithoutCredential_isMissingCredential() {
        val profile = openAi.copy(baseUrl = ProviderProfile.OPENAI_BASE_URL, authHeader = AuthHeader.Bearer)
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
        assertEquals(ProfileValidation.Valid, validate(gemini.copy(baseUrl = "not a url"), hasCredential = true))
    }

    @Test
    fun generationParameters_areRangeChecked() {
        assertEquals(listOf(ProfileProblem.TemperatureOutOfRange), problems(openAi.copy(temperature = 2.5)))
        assertEquals(listOf(ProfileProblem.TemperatureOutOfRange), problems(openAi.copy(temperature = -0.1)))
        assertEquals(listOf(ProfileProblem.TopPOutOfRange), problems(openAi.copy(topP = 0.0)))
        assertEquals(listOf(ProfileProblem.TopPOutOfRange), problems(openAi.copy(topP = 1.5)))
        assertEquals(listOf(ProfileProblem.NonPositiveMaxOutputTokens), problems(openAi.copy(maxOutputTokens = 0)))
        assertEquals(listOf(ProfileProblem.NonPositiveContextWindow), problems(openAi.copy(contextWindowHint = -1)))
        assertEquals(listOf(ProfileProblem.NonPositiveContextBudget), problems(openAi.copy(contextBudgetTokens = 0)))
        assertEquals(ProfileValidation.Valid, validate(openAi.copy(contextBudgetTokens = 32_000), false))
        assertEquals(ProfileValidation.Valid, validate(openAi.copy(temperature = 0.0, topP = 1.0), false))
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
            validate(openAi.copy(authHeader = AuthHeader.Named("api-key")), true),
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

    @Test
    fun extraBody_cannotCarryACredential() {
        val body =
            buildJsonObject {
                put("top_k", 40)
                put("api_key", "sk-123456")
                put("Access_Token", "tok-123456")
            }

        assertEquals(
            listOf(ProfileProblem.SensitiveBodyKey("Access_Token"), ProfileProblem.SensitiveBodyKey("api_key")),
            problems(openAi.copy(extraBody = body)),
        )
    }

    @Test
    fun plainHeaders_withCredentialLikeNames_areRejected() {
        for (name in listOf("X-Auth-Token", "x-access-token", "api_key", "Refresh_Token", "X-CSRF-Token")) {
            assertEquals(
                listOf(ProfileProblem.ReservedHeaderName(name)),
                problems(openAi.copy(customHeaders = mapOf(name to "v"))),
            )
        }
    }

    @Test
    fun everyAuthStyleButNone_needsACredentialOnAnyHost() {
        listOf(AuthHeader.Bearer, AuthHeader.Named("api-key"), AuthHeader.Custom("x-token", "Token ")).forEach { auth ->
            assertEquals(listOf(ProfileProblem.MissingCredential), problems(openAi.copy(authHeader = auth), hasCredential = false))
            assertEquals(emptyList<ProfileProblem>(), problems(openAi.copy(authHeader = auth), hasCredential = true))
        }
        val remote = openAi.copy(baseUrl = "https://gateway.example.com/v1", authHeader = AuthHeader.None)
        assertEquals(emptyList<ProfileProblem>(), problems(remote, hasCredential = false))
    }

    @Test
    fun headerValues_withLineBreaksOrControlCharacters_areRejected() {
        listOf("a\r\nX-Evil: 1", "a\nb", "a\u0000b", "a\u007fb").forEach { value ->
            assertEquals(
                listOf(ProfileProblem.InvalidHeaderValue("X-Trace")),
                problems(openAi.copy(customHeaders = mapOf("X-Trace" to value))),
            )
        }
        assertEquals(emptyList<ProfileProblem>(), problems(openAi.copy(customHeaders = mapOf("X-Trace" to "a\tb"))))
        assertEquals(
            listOf(ProfileProblem.InvalidHeaderValue("X-Trace")),
            problems(openAi.copy(customHeaders = mapOf("X-Trace" to "x".repeat(9000)))),
        )
    }

    @Test
    fun customAuthPrefix_withControlCharacters_isRejected() {
        val profile = openAi.copy(authHeader = AuthHeader.Custom("x-token", "Token\r\n"))
        assertEquals(listOf(ProfileProblem.InvalidHeaderValue("x-token")), problems(profile))
    }

    @Test
    fun transportHeaders_cannotBeCustomOrAuthHeaders() {
        listOf(
            "Host",
            "content-length",
            "Content-Type",
            "Transfer-Encoding",
            "Connection",
            "TE",
            "Upgrade",
            "Expect",
            "Accept-Encoding",
            "Proxy-Foo",
        ).forEach {
                name ->
            assertEquals(
                listOf(ProfileProblem.ReservedHeaderName(name)),
                problems(openAi.copy(customHeaders = mapOf(name to "v"))),
            )
            assertEquals(
                listOf(ProfileProblem.ReservedHeaderName(name)),
                problems(openAi.copy(authHeader = AuthHeader.Custom(name, ""))),
            )
        }
    }

    @Test
    fun secretHeaders_mayCarryCredentialLikeNames() {
        val profile = openAi.copy(secretHeaderNames = setOf("X-Api-Key", "Cookie"))

        assertEquals(ProfileValidation.Valid, validate(profile, hasCredential = false))
    }

    @Test
    fun secretHeaders_cannotBeTransportHeadersOrTheCredentialHeader() {
        assertEquals(
            listOf(ProfileProblem.ReservedHeaderName("Host")),
            problems(openAi.copy(secretHeaderNames = setOf("Host"))),
        )
        assertEquals(
            listOf(ProfileProblem.ReservedHeaderName("Authorization")),
            problems(openAi.copy(authHeader = AuthHeader.Bearer, secretHeaderNames = setOf("Authorization"))),
        )
        assertEquals(
            listOf(ProfileProblem.ReservedHeaderName("x-key")),
            problems(openAi.copy(authHeader = AuthHeader.Named("X-Key"), secretHeaderNames = setOf("x-key"))),
        )
    }

    @Test
    fun secretHeaders_mayUseAuthorizationWhenNoCredentialIsSent() {
        assertEquals(ProfileValidation.Valid, validate(openAi.copy(secretHeaderNames = setOf("Authorization")), hasCredential = false))
    }

    @Test
    fun secretHeaders_cannotRepeatAPlainHeaderOrThemselves() {
        assertEquals(
            listOf(ProfileProblem.HeaderDefinedTwice("x-org")),
            problems(openAi.copy(customHeaders = mapOf("X-Org" to "acme"), secretHeaderNames = setOf("x-org"))),
        )
        assertEquals(
            listOf(ProfileProblem.HeaderDefinedTwice("X-TOKEN")),
            problems(openAi.copy(secretHeaderNames = linkedSetOf("x-token", "X-TOKEN"))),
        )
    }

    @Test
    fun secretHeaders_withInvalidNames_areReported() {
        assertEquals(
            listOf(ProfileProblem.InvalidHeaderName("bad name")),
            problems(openAi.copy(secretHeaderNames = setOf("bad name"))),
        )
    }

    @Test
    fun secretHeaders_withoutAStoredValue_areReported() {
        val profile = openAi.copy(secretHeaderNames = setOf("X-Token"))

        val result =
            ProviderProfileValidator.validate(
                profile,
                hasCredential = true,
                policy = TransportPolicy(cleartextAvailable = true),
                missingSecretHeaders = listOf("X-Token"),
            )

        assertEquals(ProfileValidation.Invalid(listOf(ProfileProblem.MissingSecretHeader("X-Token"))), result)
    }

    @Test
    fun geminiIgnoresSecretHeaders() {
        assertEquals(ProfileValidation.Valid, validate(gemini.copy(secretHeaderNames = setOf("Host")), hasCredential = true))
    }

    @Test
    fun cleartext_needsBothTheBuildAndTheProfile() {
        val http = openAi.copy(allowCleartextHttp = false)
        assertEquals(
            listOf(ProfileProblem.BaseUrl(BaseUrlValidator.Problem.CLEARTEXT_REQUIRES_DEV_MODE)),
            problems(http),
        )
        val releasePolicy = TransportPolicy(cleartextAvailable = false)
        assertEquals(
            (ProviderProfileValidator.validate(openAi, true, emptyList(), releasePolicy) as ProfileValidation.Invalid).problems,
            listOf(ProfileProblem.BaseUrl(BaseUrlValidator.Problem.CLEARTEXT_REQUIRES_DEV_MODE)),
        )
        assertEquals(ProfileValidation.Valid, validate(openAi, true))
    }

    @Test
    fun toolLimits_mustBeWithinTheirRange() {
        fun with(
            maxTools: Int = ToolCallingSettings.DEFAULT_MAX_TOOLS,
            chars: Int = ToolCallingSettings.DEFAULT_MAX_TOOL_METADATA_CHARS,
        ) = problems(openAi.copy(toolCalling = ToolCallingSettings(maxTools = maxTools, maxToolMetadataChars = chars)))

        assertEquals(emptyList<ProfileProblem>(), with())
        assertEquals(emptyList<ProfileProblem>(), with(maxTools = ToolCallingSettings.MAX_TOOLS_LIMIT))
        assertEquals(listOf(ProfileProblem.ToolCountLimitOutOfRange), with(maxTools = 0))
        assertEquals(listOf(ProfileProblem.ToolCountLimitOutOfRange), with(maxTools = ToolCallingSettings.MAX_TOOLS_LIMIT + 1))
        assertEquals(listOf(ProfileProblem.ToolMetadataLimitOutOfRange), with(chars = ToolCallingSettings.MIN_TOOL_METADATA_CHARS - 1))
        assertEquals(
            listOf(ProfileProblem.ToolMetadataLimitOutOfRange),
            with(chars = ToolCallingSettings.MAX_TOOL_METADATA_CHARS_LIMIT + 1),
        )
    }
}
