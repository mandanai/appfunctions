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
package com.example.appfunctions.agent.security

import com.example.appfunctions.agent.security.BaseUrlValidator.Problem
import com.example.appfunctions.agent.security.BaseUrlValidator.Result
import org.junit.Assert.assertEquals
import org.junit.Test

class BaseUrlValidatorTest {
    private fun problem(url: String): Problem? = (BaseUrlValidator.validate(url) as? Result.Invalid)?.problem

    @Test
    fun `https URLs are valid and a trailing slash is removed`() {
        assertEquals(
            Result.Valid("https://api.openai.com/v1", "api.openai.com"),
            BaseUrlValidator.validate("  https://api.openai.com/v1/  "),
        )
        assertEquals(
            Result.Valid("https://example.com:8443/openai/v1", "example.com"),
            BaseUrlValidator.validate("HTTPS://Example.com:8443/openai/v1"),
        )
    }

    @Test
    fun `plain http is allowed for local hosts only`() {
        listOf("localhost", "127.0.0.1", "10.0.2.2").forEach {
            assertEquals(null, problem("http://$it:11434/v1"))
        }
        assertEquals(Problem.CLEARTEXT_NOT_ALLOWED, problem("http://192.168.1.5:11434/v1"))
        assertEquals(Problem.CLEARTEXT_NOT_ALLOWED, problem("http://api.openai.com/v1"))
        assertEquals(Problem.CLEARTEXT_NOT_ALLOWED, problem("http://localhost.evil.com/v1"))
    }

    @Test
    fun `invalid input is classified`() {
        assertEquals(Problem.BLANK, problem("   "))
        assertEquals(Problem.UNSUPPORTED_SCHEME, problem("ftp://example.com"))
        assertEquals(Problem.UNSUPPORTED_SCHEME, problem("example.com/v1"))
        assertEquals(Problem.MISSING_HOST, problem("https:///v1"))
        assertEquals(Problem.MALFORMED, problem("https://exa mple.com"))
    }

    @Test
    fun `credentials in the URL, queries and fragments are rejected`() {
        assertEquals(Problem.HAS_USER_INFO, problem("https://user:pass@example.com/v1"))
        assertEquals(Problem.MALFORMED, problem("https://example.com/v1?key=secret"))
        assertEquals(Problem.MALFORMED, problem("https://example.com/v1#frag"))
    }
}
