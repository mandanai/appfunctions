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
package com.example.appfunctions.agent.llm.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class RetryAfterTest {
    private val clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)

    @Test
    fun `delta seconds are read`() {
        assertEquals(Duration.ofSeconds(7), parseRetryAfter("7", clock))
        assertEquals(Duration.ofSeconds(0), parseRetryAfter(" 0 ", clock))
    }

    @Test
    fun `an HTTP date is the wait until then`() {
        assertEquals(Duration.ofSeconds(90), parseRetryAfter("Thu, 01 Jan 2026 00:01:30 GMT", clock))
    }

    @Test
    fun `a date in the past is no wait`() {
        assertEquals(Duration.ZERO, parseRetryAfter("Wed, 31 Dec 2025 23:00:00 GMT", clock))
    }

    @Test
    fun `absent, negative and unparseable values are null`() {
        assertNull(parseRetryAfter(null, clock))
        assertNull(parseRetryAfter("", clock))
        assertNull(parseRetryAfter("-5", clock))
        assertNull(parseRetryAfter("soon", clock))
    }
}
