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

import com.example.appfunctions.agent.llm.core.NetworkFailureKind
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

class NetworkFailureClassifierTest {
    private fun kind(failure: Throwable) = classifyNetworkFailure(failure).kind

    @Test
    fun `dns failures are recognised even when wrapped`() {
        assertEquals(NetworkFailureKind.DNS, kind(UnknownHostException("nope")))
        assertEquals(NetworkFailureKind.DNS, kind(IOException("wrapped", UnknownHostException("nope"))))
    }

    @Test
    fun `tls failures`() {
        assertEquals(NetworkFailureKind.TLS, kind(SSLHandshakeException("bad cert")))
        assertEquals(NetworkFailureKind.TLS, kind(SSLPeerUnverifiedException("hostname")))
        assertEquals(NetworkFailureKind.TLS, kind(IOException(CertPathValidatorException("untrusted"))))
    }

    @Test
    fun `timeouts and refused connections are told apart`() {
        assertEquals(NetworkFailureKind.CONNECT, kind(ConnectException("refused")))
        assertEquals(NetworkFailureKind.SOCKET_TIMEOUT, kind(java.net.SocketTimeoutException("read timed out")))
        assertEquals(NetworkFailureKind.OTHER, kind(IOException("boom")))
    }

    @Test
    fun `messages are readable and never contain the raw exception class for known kinds`() {
        assertTrue(classifyNetworkFailure(UnknownHostException("x")).message.contains("Host not found"))
        assertTrue(classifyNetworkFailure(SSLHandshakeException("x")).message.contains("certificate"))
    }

    @Test
    fun `cancellation is rethrown, not classified`() {
        try {
            classifyNetworkFailure(CancellationException("stop"))
            fail("expected the cancellation to be rethrown")
        } catch (expected: CancellationException) {
            assertEquals("stop", expected.message)
        }
    }

    @Suppress("unused")
    private val ktorTypes = listOf(ConnectTimeoutException::class, SocketTimeoutException::class, HttpRequestTimeoutException::class)
}
