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
import com.example.appfunctions.agent.llm.security.Redactor
import com.example.appfunctions.agent.llm.transport.parseRetryAfter
import java.net.URI

/**
 * Maps a non-2xx response to the provider-neutral error; [detail] is the provider's own error text.
 * [locationHeader] is only read for redirects, and only its host is reported.
 */
fun llmErrorForStatus(
    status: Int,
    detail: String,
    retryAfterHeader: String? = null,
    locationHeader: String? = null,
): LlmError {
    @Suppress("NAME_SHADOWING")
    val detail = Redactor.Default.redactText(detail)
    val retryAfterSeconds = parseRetryAfter(retryAfterHeader)?.seconds
    return when (status) {
        401, 403 -> LlmError.Authentication(detail)
        408 -> LlmError.Network(detail, kind = NetworkFailureKind.REQUEST_TIMEOUT)
        413 -> LlmError.InvalidRequest("$detail (the conversation or tool list is too large for this server)")
        429 -> LlmError.RateLimited(detail, retryAfterSeconds)
        in 300..399 -> LlmError.InvalidRequest(redirectMessage(locationHeader))
        in 400..499 -> LlmError.InvalidRequest(detail)
        else -> LlmError.Server(status, detail, retryAfterSeconds)
    }
}

private fun redirectMessage(location: String?): String {
    val host = location?.let { runCatching { URI(it).host }.getOrNull() }
    val target = host?.let { " to $it" }.orEmpty()
    return "The server redirected$target. Redirects are not followed; update the base URL."
}
