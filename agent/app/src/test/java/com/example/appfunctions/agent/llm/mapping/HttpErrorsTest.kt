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
package com.example.appfunctions.agent.llm.mapping

import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.NetworkFailureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpErrorsTest {
    @Test
    fun `authentication statuses`() {
        assertTrue(llmErrorForStatus(401, "x") is LlmError.Authentication)
        assertTrue(llmErrorForStatus(403, "x") is LlmError.Authentication)
    }

    @Test
    fun `408 is a request timeout`() {
        assertEquals(NetworkFailureKind.REQUEST_TIMEOUT, (llmErrorForStatus(408, "x") as LlmError.Network).kind)
    }

    @Test
    fun `429 and 503 carry the server's wait`() {
        assertEquals(7L, (llmErrorForStatus(429, "x", "7") as LlmError.RateLimited).retryAfterSeconds)
        assertEquals(9L, (llmErrorForStatus(503, "x", "9") as LlmError.Server).retryAfterSeconds)
        assertEquals(null, (llmErrorForStatus(500, "x", "soon") as LlmError.Server).retryAfterSeconds)
    }

    @Test
    fun `other client errors are invalid requests and 413 says why`() {
        assertTrue(llmErrorForStatus(400, "x") is LlmError.InvalidRequest)
        assertTrue(llmErrorForStatus(404, "x") is LlmError.InvalidRequest)
        assertTrue(llmErrorForStatus(413, "x").message.contains("too large"))
    }

    @Test
    fun `a redirect names only the target host`() {
        val error = llmErrorForStatus(302, "x", locationHeader = "https://evil.example/path?key=secret")
        assertTrue(error is LlmError.InvalidRequest)
        assertTrue(error.message.contains("evil.example"))
        assertFalse(error.message.contains("secret"))
        assertTrue(llmErrorForStatus(307, "x").message.contains("Redirects are not followed"))
    }

    @Test
    fun `5xx statuses are server errors`() {
        listOf(500, 502, 503, 504).forEach { assertEquals(it, (llmErrorForStatus(it, "x") as LlmError.Server).status) }
    }
}
