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

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** Reads a `Retry-After` header, which is either delta-seconds or an HTTP date; null when absent, negative or unparseable. */
fun parseRetryAfter(
    header: String?,
    clock: Clock = Clock.systemUTC(),
): Duration? {
    val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    value.toLongOrNull()?.let { seconds -> return if (seconds >= 0) Duration.ofSeconds(seconds) else null }
    val date =
        try {
            ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME.withZone(ZoneOffset.UTC)).toInstant()
        } catch (e: DateTimeParseException) {
            return null
        }
    val wait = Duration.between(Instant.now(clock), date)
    return if (wait.isNegative) Duration.ZERO else wait
}
