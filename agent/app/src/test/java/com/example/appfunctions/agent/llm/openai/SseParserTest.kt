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
package com.example.appfunctions.agent.llm.openai

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SseParserTest {
    private suspend fun events(vararg lines: String) = flowOf(*lines).sseEvents().toList()

    @Test
    fun `an event is the data lines up to the blank line`() =
        runTest {
            assertEquals(listOf("a", "b"), events("data: a", "", "data: b", ""))
        }

    @Test
    fun `data lines of one event are joined with newlines`() =
        runTest {
            assertEquals(listOf("one\ntwo"), events("data: one", "data: two", ""))
        }

    @Test
    fun `comments and other fields are ignored`() =
        runTest {
            assertEquals(listOf("x"), events(": keep-alive", "event: message", "id: 1", "data:x", ""))
        }

    @Test
    fun `an event still open at the end of the stream is emitted`() =
        runTest {
            assertEquals(listOf("last"), events("data: last"))
        }

    @Test
    fun `blank lines without data produce no event`() =
        runTest {
            assertEquals(emptyList<String>(), events("", "", ": ping", ""))
        }
}
