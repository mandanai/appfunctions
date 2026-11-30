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
package com.example.appfunctions.agent.ui.common

import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.NetworkFailureKind

/**
 * What to tell the person about [this] and what to do next. The server's own wording is only quoted
 * where it is the best explanation there is, since it is in whatever language the server uses.
 */
fun LlmError.toUiText(): UiText =
    when (this) {
        is LlmError.Authentication -> UiText(R.string.llm_error_authentication)
        is LlmError.Network ->
            UiText(
                when (kind) {
                    NetworkFailureKind.DNS -> R.string.llm_error_network_dns
                    NetworkFailureKind.TLS -> R.string.llm_error_network_tls
                    NetworkFailureKind.CONNECT -> R.string.llm_error_network_connect
                    NetworkFailureKind.SOCKET_TIMEOUT -> R.string.llm_error_network_socket_timeout
                    NetworkFailureKind.REQUEST_TIMEOUT -> R.string.llm_error_network_request_timeout
                    NetworkFailureKind.OTHER -> R.string.llm_error_network_other
                },
            )
        is LlmError.RateLimited ->
            when {
                quotaExhausted -> UiText(R.string.llm_error_quota)
                retryAfterSeconds != null -> UiText(R.string.llm_error_rate_limited_seconds, listOf(retryAfterSeconds))
                else -> UiText(R.string.llm_error_rate_limited)
            }
        is LlmError.InvalidRequest -> UiText(R.string.llm_error_invalid_request, listOf(message))
        is LlmError.Server -> UiText(R.string.llm_error_server, listOf(status))
        is LlmError.NotConfigured -> UiText(R.string.llm_error_not_configured)
        is LlmError.Unsupported -> UiText(R.string.llm_error_unsupported, listOf(capability))
        is LlmError.MalformedResponse -> UiText(R.string.llm_error_malformed, listOf(message))
    }
