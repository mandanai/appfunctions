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

import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.NetworkFailureKind
import com.example.appfunctions.agent.llm.security.Redactor
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CancellationException
import java.net.ConnectException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/** Turns whatever a failed exchange threw into the provider-neutral error; cancellation is rethrown, never classified. */
fun classifyNetworkFailure(failure: Throwable): LlmError.Network {
    if (failure is CancellationException) throw failure
    val chain = generateSequence(failure) { it.cause?.takeIf { cause -> cause !== it } }.take(MAX_CAUSE_DEPTH).toList()
    val kind =
        when {
            chain.any { it is UnknownHostException } -> NetworkFailureKind.DNS
            chain.any { it is SSLException || it is CertPathValidatorException || it is CertificateException } -> NetworkFailureKind.TLS
            chain.any { it is HttpRequestTimeoutException } -> NetworkFailureKind.REQUEST_TIMEOUT
            chain.any { it is ConnectTimeoutException || it is ConnectException } -> NetworkFailureKind.CONNECT
            chain.any { it is SocketTimeoutException || it is java.net.SocketTimeoutException } -> NetworkFailureKind.SOCKET_TIMEOUT
            else -> NetworkFailureKind.OTHER
        }
    return LlmError.Network(messageFor(kind, failure), failure, kind)
}

private fun messageFor(
    kind: NetworkFailureKind,
    failure: Throwable,
): String =
    when (kind) {
        NetworkFailureKind.DNS -> "Host not found. Check the base URL and your connection."
        NetworkFailureKind.TLS -> "Could not verify the server's certificate or complete the TLS handshake."
        NetworkFailureKind.CONNECT -> "Could not connect to the server."
        NetworkFailureKind.SOCKET_TIMEOUT -> "The server stopped responding."
        NetworkFailureKind.REQUEST_TIMEOUT -> "The request took too long."
        NetworkFailureKind.OTHER -> "Network error: ${Redactor.Default.redactText(failure.message ?: failure.javaClass.simpleName)}"
    }

private const val MAX_CAUSE_DEPTH = 8
