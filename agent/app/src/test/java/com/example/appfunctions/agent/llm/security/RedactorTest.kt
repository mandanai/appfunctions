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
package com.example.appfunctions.agent.llm.security

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.llm.configuration.AuthHeader
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.Secret
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactorTest {
    private val redactor = Redactor.Default

    @Test
    fun redactText_masksTheRequiredHeaderLines() {
        val text =
            """
            Authorization: Bearer sk-live-1234567890
            Cookie: session=abcdef123456
            Set-Cookie: id=zyxwvu987654; HttpOnly
            X-API-Key: key-9876543210
            Content-Type: application/json
            """.trimIndent()

        val result = redactor.redactText(text)

        for (leaked in listOf("sk-live-1234567890", "abcdef123456", "zyxwvu987654", "key-9876543210")) {
            assertFalse("$leaked leaked in: $result", result.contains(leaked))
        }
        assertTrue(result.contains("Content-Type: application/json"))
    }

    @Test
    fun redactText_masksSensitiveJsonFieldsAndKeepsTheRest() {
        val json =
            """{"api_key":"sk-live-1234567890","access_token":"tok_abcdefgh","refresh_token":"r_123456789","model":"gpt-x"}"""

        val result = redactor.redactText(json)

        assertEquals(
            """{"api_key":"***","access_token":"***","refresh_token":"***","model":"gpt-x"}""",
            result,
        )
    }

    @Test
    fun redactText_masksQueryParametersAndUserInfoInUrls() {
        val result =
            redactor.redactText(
                "wss://generativelanguage.example/ws?key=AIzaSy123456789&alt=sse failed; " +
                    "https://user:hunter2@gateway.example/v1?access_token=abc123456",
            )

        assertEquals(
            "wss://generativelanguage.example/ws?key=***&alt=sse failed; https://***@gateway.example/v1?access_token=***",
            result,
        )
    }

    @Test
    fun redactText_masksBearerTokensInProse() {
        val result = redactor.redactText("The server rejected 'Bearer eyJhbGciOi.payload.sig' as expired")

        assertFalse(result.contains("eyJhbGciOi"))
        assertTrue(result.contains("Bearer ***"))
    }

    @Test
    fun redactText_masksALiteralSecretTheServerEchoesBack() {
        val secret = "gw-secret/value+123"
        val redactor = Redactor(literalSecrets = listOf(secret))

        val plain = redactor.redactText("Invalid credential gw-secret/value+123 for tenant")
        val encoded = redactor.redactText("GET /v1?x=gw-secret%2Fvalue%2B123 rejected")

        assertEquals("Invalid credential *** for tenant", plain)
        assertFalse(encoded.contains("gw-secret"))
    }

    @Test
    fun redactText_leavesShortLiteralsAlone() {
        assertEquals("abcdef", Redactor(literalSecrets = listOf("abc")).redactText("abcdef"))
    }

    @Test
    fun redactText_masksUserConfiguredSensitiveHeaders() {
        val redactor = Redactor(sensitiveHeaderNames = listOf("X-Tenant-Token"))

        assertEquals("x-tenant-token: ***", redactor.redactText("x-tenant-token: t-123456"))
        assertEquals("""{"X-Tenant-Token":"***"}""", redactor.redactText("""{"X-Tenant-Token":"t-123456"}"""))
        assertEquals("x-tenant-token: t-123456", Redactor.Default.redactText("x-tenant-token: t-123456"))
    }

    @Test
    fun redactText_isIdempotentAndLeavesPlainTextAlone() {
        val once = redactor.redactText("Authorization: Bearer abcdefgh and key=secret12345")

        assertEquals(once, redactor.redactText(once))
        assertEquals("The model gpt-x is not available", redactor.redactText("The model gpt-x is not available"))
        assertEquals("monkey=banana", redactor.redactText("monkey=banana"))
    }

    @Test
    fun redactHeaders_masksCredentialHeadersCaseInsensitively() {
        val result =
            redactor.redactHeaders(
                mapOf(
                    "AUTHORIZATION" to listOf("Bearer abcdefgh"),
                    "x-api-key" to listOf("k-1234567"),
                    "Accept" to listOf("application/json"),
                ),
            )

        assertEquals(listOf("***"), result["AUTHORIZATION"])
        assertEquals(listOf("***"), result["x-api-key"])
        assertEquals(listOf("application/json"), result["Accept"])
    }

    @Test
    fun forConfiguration_addsTheCredentialHeaderSecretHeadersAndLiteralValues() {
        val profile =
            ProviderProfile(
                id = "gw",
                displayName = "Gateway",
                providerType = LlmProviderName.OPENAI_COMPATIBLE,
                baseUrl = "https://gw.example/v1",
                authHeader = AuthHeader.Custom("X-Gateway-Auth", "Token "),
                secretHeaderNames = setOf("X-Org-Secret"),
            )
        val configuration =
            ProviderConfiguration.OpenAiCompatible(
                profile = profile,
                baseUrl = "https://gw.example/v1",
                apiKey = Secret("primary-credential-1"),
                secretHeaders = mapOf("X-Org-Secret" to Secret("org-credential-2")),
            )

        val result =
            Redactor.forConfiguration(configuration).redactText(
                "X-Gateway-Auth: Token primary-credential-1\nX-Org-Secret: org-credential-2\nnote org-credential-2",
            )

        assertFalse(result.contains("primary-credential-1"))
        assertFalse(result.contains("org-credential-2"))
    }

    @Test
    fun isSensitiveKey_recognisesCredentialFieldNames() {
        assertTrue(redactor.isSensitiveKey("access_token"))
        assertTrue(redactor.isSensitiveKey("API-KEY"))
        assertTrue(redactor.isSensitiveKey("Authorization"))
        assertFalse(redactor.isSensitiveKey("max_tokens"))
    }
}
