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

import java.net.URI
import java.net.URISyntaxException

/** Validates the base URL of an OpenAI-compatible server before any request or credential is sent to it. */
object BaseUrlValidator {
    /** Hosts reachable over plain HTTP in builds that allow it; mirrors `src/debug/res/xml/network_security_config.xml`. */
    val CLEARTEXT_HOSTS: Set<String> = setOf("localhost", "127.0.0.1", "10.0.2.2")

    enum class Problem {
        BLANK,
        MALFORMED,
        UNSUPPORTED_SCHEME,
        MISSING_HOST,
        HAS_USER_INFO,
        CLEARTEXT_NOT_ALLOWED,
        CLEARTEXT_REQUIRES_DEV_MODE,
    }

    sealed interface Result {
        data class Valid(val normalizedUrl: String, val host: String) : Result

        data class Invalid(val problem: Problem) : Result
    }

    /** [allowCleartext] is true only when the build permits cleartext and the profile explicitly asks for it. */
    fun validate(
        input: String,
        allowCleartext: Boolean = false,
    ): Result {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return Result.Invalid(Problem.BLANK)
        val uri =
            try {
                URI(trimmed)
            } catch (e: URISyntaxException) {
                return Result.Invalid(Problem.MALFORMED)
            }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") return Result.Invalid(Problem.UNSUPPORTED_SCHEME)
        val host = uri.host?.lowercase() ?: return Result.Invalid(Problem.MISSING_HOST)
        if (uri.userInfo != null) return Result.Invalid(Problem.HAS_USER_INFO)
        if (uri.query != null || uri.fragment != null) return Result.Invalid(Problem.MALFORMED)
        if (scheme == "http") {
            if (host !in CLEARTEXT_HOSTS) return Result.Invalid(Problem.CLEARTEXT_NOT_ALLOWED)
            if (!allowCleartext) return Result.Invalid(Problem.CLEARTEXT_REQUIRES_DEV_MODE)
        }
        val port = if (uri.port == -1) "" else ":${uri.port}"
        return Result.Valid(normalizedUrl = "$scheme://$host$port${uri.rawPath.orEmpty().trimEnd('/')}", host = host)
    }
}
