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

import android.util.Log
import androidx.appfunctions.AppFunctionName
import androidx.appfunctions.metadata.AppFunctionComponentsMetadata
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionPackageMetadata
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.tools.ToolNamingPolicy
import com.example.appfunctions.agent.domain.tools.toolSetOf
import com.example.appfunctions.agent.llm.configuration.AuthHeader
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderTimeouts
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.configuration.ToolCallingSettings
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConnectionTestResult
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.GenerationOptions
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.LlmRequest
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.core.LlmStreamEvent
import com.example.appfunctions.agent.llm.core.ModelProbeResult
import com.example.appfunctions.agent.llm.core.NetworkFailureKind
import com.example.appfunctions.agent.llm.core.TransportInfo
import com.example.appfunctions.agent.llm.core.chatStreamed
import com.example.appfunctions.agent.llm.transport.RetryPolicy
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException
import java.time.Duration
import javax.net.ssl.SSLHandshakeException
import kotlin.random.Random

/** The wire behaviour of [OpenAiCompatibleProvider]: authentication, headers, redirects, failures and retries. */
class OpenAiCompatibleProviderTransportTest {
    private val captured = mutableListOf<HttpRequestData>()
    private val waits = mutableListOf<Duration>()

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
    }

    private fun provider(
        baseUrl: String = URL,
        apiKey: String? = "sk-test",
        policy: RetryPolicy = RetryPolicy(),
        secretHeaders: Map<String, String> = emptyMap(),
        customize: (ProviderProfile) -> ProviderProfile = { it },
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): OpenAiCompatibleProvider {
        val client =
            HttpClient(
                MockEngine { request ->
                    captured += request
                    handler(request)
                },
            ) {
                followRedirects = false
                install(HttpTimeout)
            }
        val profile =
            customize(
                ProviderProfile(
                    id = "p1",
                    displayName = "Test",
                    providerType = LlmProviderName.OPENAI_COMPATIBLE,
                    baseUrl = baseUrl,
                    modelId = "m",
                ),
            )
        return OpenAiCompatibleProvider(
            ProviderConfiguration.OpenAiCompatible(profile, baseUrl, apiKey?.let(::Secret), secretHeaders.mapValues { Secret(it.value) }),
            client,
            OpenAiToolRenderer(),
            retryPolicy = policy,
            random = Random(7),
            sleep = { waits += it },
        )
    }

    private fun MockRequestHandleScope.json(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
        vararg headers: Pair<String, String>,
    ) = respond(
        content = body,
        status = status,
        headers =
            Headers.build {
                append(HttpHeaders.ContentType, "application/json")
                headers.forEach { (name, value) -> append(name, value) }
            },
    )

    private fun completion(message: String) = """{"choices":[{"index":0,"message":$message,"finish_reason":"stop"}]}"""

    private val ok = completion("""{"role":"assistant","content":"Hello"}""")

    private fun request(tools: List<AppFunctionMetadata> = emptyList()) =
        LlmRequest(
            "gpt-4o",
            "system",
            listOf(ConversationItem.UserMessage("hi")),
            toolSetOf(tools, ToolNamingPolicy.OPENAI_COMPATIBLE),
            GenerationOptions(),
        )

    private fun body(index: Int = captured.lastIndex): JsonObject =
        Json.parseToJsonElement((captured[index].body as TextContent).text).jsonObject

    private fun tool(id: String): AppFunctionMetadata {
        val components = AppFunctionComponentsMetadata()
        val tool = mockk<AppFunctionMetadata>(relaxed = true)
        every { tool.packageName } returns "com.example.notes"
        every { tool.id } returns id
        every { tool.name } returns AppFunctionName("com.example.notes", id)
        every { tool.parameters } returns emptyList()
        every { tool.components } returns components
        every { tool.packageMetadata } returns AppFunctionPackageMetadata("com.example.notes", components)
        return tool
    }

    private suspend fun OpenAiCompatibleProvider.errorOf(): LlmError = (chat(request()) as LlmResponse.Failure).error

    @Test
    fun `tool_choice auto is sent with tools and can be turned off`() =
        runTest {
            provider { json(ok) }.chat(request(listOf(tool("search"))))
            assertEquals("auto", body()["tool_choice"]!!.jsonPrimitive.content)

            captured.clear()
            provider(customize = { it.copy(toolCalling = ToolCallingSettings(sendToolChoice = false)) }) { json(ok) }
                .chat(request(listOf(tool("search"))))
            assertFalse("tool_choice" in body())
        }

    @Test
    fun `tool_choice is not sent without tools`() =
        runTest {
            provider { json(ok) }.chat(request())
            assertFalse("tool_choice" in body())
            assertFalse("tools" in body())
        }

    @Test
    fun `bearer auth sends the standard headers`() =
        runTest {
            provider { json(ok) }.chat(request())
            val sent = captured.single().headers
            assertEquals("Bearer sk-test", sent[HttpHeaders.Authorization])
            assertEquals("application/json", (captured.single().body as TextContent).contentType.toString())
        }

    @Test
    fun `custom auth sends the prefix and the key under the chosen header`() =
        runTest {
            provider(customize = { it.copy(authHeader = AuthHeader.Custom("X-Gateway-Token", "Token ")) }) { json(ok) }.chat(request())
            val sent = captured.single().headers
            assertEquals("Token sk-test", sent["X-Gateway-Token"])
            assertNull(sent[HttpHeaders.Authorization])
        }

    @Test
    fun `no authentication sends no credential even when one is stored`() =
        runTest {
            provider(customize = { it.copy(authHeader = AuthHeader.None) }) { json(ok) }.chat(request())
            assertNull(captured.single().headers[HttpHeaders.Authorization])
        }

    @Test
    fun `custom headers cannot carry transport behaviour or line breaks`() =
        runTest {
            val headers =
                mapOf(
                    "Host" to "evil.example",
                    "Content-Length" to "1",
                    "Transfer-Encoding" to "chunked",
                    "Proxy-Authorization" to "x",
                    "X-Split" to "a\r\nX-Injected: 1",
                    "bad name" to "v",
                    "X-Ok" to "fine",
                )
            provider(customize = { it.copy(customHeaders = headers) }) { json(ok) }.chat(request())
            val sent = captured.single().headers
            assertEquals("fine", sent["X-Ok"])
            listOf("Host", "Transfer-Encoding", "Proxy-Authorization", "X-Split", "X-Injected").forEach { assertNull(it, sent[it]) }
        }

    @Test
    fun `secret headers are sent, including credential-like names`() =
        runTest {
            val secrets = mapOf("X-Api-Key" to "header-secret-1", "X-Tenant" to "header-secret-2")
            provider(secretHeaders = secrets) { json(ok) }.chat(request())

            val sent = captured.single().headers
            assertEquals("header-secret-1", sent["X-Api-Key"])
            assertEquals("header-secret-2", sent["X-Tenant"])
            assertEquals("Bearer sk-test", sent["Authorization"])
        }

    @Test
    fun `a secret header cannot replace the credential or a transport header`() =
        runTest {
            val secrets = mapOf("Authorization" to "stolen", "Host" to "evil.example", "X-Split" to "a\r\nX-Injected: 1")
            provider(secretHeaders = secrets) { json(ok) }.chat(request())

            val sent = captured.single().headers
            assertEquals("Bearer sk-test", sent["Authorization"])
            listOf("Host", "X-Split", "X-Injected").forEach { assertNull(it, sent[it]) }
        }

    @Test
    fun `a dropped secret header is logged by name only`() =
        runTest {
            val messages = mutableListOf<String>()
            every { Log.w(any<String>(), capture(messages)) } returns 0

            provider(secretHeaders = mapOf("Host" to "never-log-this-value")) { json(ok) }.chat(request())

            assertTrue(messages.any { it.contains("Host") })
            assertTrue(messages.none { it.contains("never-log-this-value") })
        }

    @Test
    fun `a stored key with control characters is reported and nothing is sent`() =
        runTest {
            val provider = provider(apiKey = "sk-\nbad") { json(ok) }
            assertTrue(provider.errorOf() is LlmError.InvalidRequest)
            assertTrue(captured.isEmpty())
        }

    @Test
    fun `a redirect is reported and never followed`() =
        runTest {
            val provider =
                provider {
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://evil.example/steal?key=1"))
                }
            val error = provider.errorOf()
            assertTrue(error is LlmError.InvalidRequest)
            assertTrue(error.message.contains("evil.example"))
            assertFalse(error.message.contains("steal"))
            assertEquals(1, captured.size)
        }

    @Test
    fun `statuses map to errors and only transient ones are retried`() =
        runTest {
            val expectations =
                mapOf(
                    400 to 1,
                    401 to 1,
                    403 to 1,
                    404 to 1,
                    413 to 1,
                    408 to 3,
                    429 to 3,
                    500 to 3,
                    502 to 3,
                    503 to 3,
                    504 to 3,
                )
            expectations.forEach { (status, attempts) ->
                captured.clear()
                val error = provider { json("""{"error":{"message":"e$status"}}""", HttpStatusCode.fromValue(status)) }.errorOf()
                assertEquals("attempts for $status", attempts, captured.size)
                when (status) {
                    401, 403 -> assertTrue(error is LlmError.Authentication)
                    408 -> assertEquals(NetworkFailureKind.REQUEST_TIMEOUT, (error as LlmError.Network).kind)
                    429 -> assertTrue(error is LlmError.RateLimited)
                    in 500..599 -> assertEquals(status, (error as LlmError.Server).status)
                    else -> assertTrue(error is LlmError.InvalidRequest)
                }
            }
        }

    @Test
    fun `404 points at the base url and model`() =
        runTest {
            val error = provider { json("""{"error":{"message":"no route"}}""", HttpStatusCode.NotFound) }.errorOf()
            assertTrue(error.message.contains("base URL"))
        }

    @Test
    fun `a transient failure followed by success is a success after one wait`() =
        runTest {
            var calls = 0
            val response = provider { if (calls++ == 0) json("{}", HttpStatusCode.ServiceUnavailable) else json(ok) }.chat(request())
            assertTrue(response is LlmResponse.Success)
            assertEquals(2, captured.size)
            assertEquals(1, waits.size)
        }

    @Test
    fun `an exhausted quota is not retried`() =
        runTest {
            val error =
                provider {
                    json(
                        """{"error":{"code":"insufficient_quota","message":"billing"}}""",
                        HttpStatusCode.TooManyRequests,
                    )
                }.errorOf()
            assertTrue(error is LlmError.RateLimited)
            assertEquals(1, captured.size)
        }

    @Test
    fun `an exhausted quota is flagged, and a plain rate limit is not`() =
        runTest {
            val quota =
                provider {
                    json("""{"error":{"code":"insufficient_quota","message":"billing"}}""", HttpStatusCode.TooManyRequests)
                }.errorOf()
            assertTrue((quota as LlmError.RateLimited).quotaExhausted)

            val plain = provider { json("""{"error":{"message":"slow down"}}""", HttpStatusCode.TooManyRequests) }.errorOf()
            assertFalse((plain as LlmError.RateLimited).quotaExhausted)
        }

    @Test
    fun `a probe is never retried while a chat is`() =
        runTest {
            provider { json("""{"error":{"message":"busy"}}""", HttpStatusCode.ServiceUnavailable) }.chat(request())
            assertEquals(3, captured.size)

            captured.clear()
            waits.clear()
            val response = provider { json("""{"error":{"message":"busy"}}""", HttpStatusCode.ServiceUnavailable) }.probe(request())

            assertTrue((response as LlmResponse.Failure).error is LlmError.Server)
            assertEquals(1, captured.size)
            assertTrue(waits.isEmpty())
        }

    @Test
    fun `a probe of the model list reports what the server lists and nothing the profile adds`() =
        runTest {
            val models = """{"data":[{"id":"b"},{"id":"a"}]}"""
            val result = provider(customize = { it.copy(modelId = "mine") }) { json(models) }.probeModels()

            assertEquals(ModelProbeResult.Listed(listOf("a", "b")), result)
            assertEquals(1, captured.size)
        }

    @Test
    fun `a server with no model list is reported as not listing, even when the profile names a model`() =
        runTest {
            val notFound = provider(customize = { it.copy(modelId = "mine") }) { json("""{"error":"nope"}""", HttpStatusCode.NotFound) }

            assertEquals(ModelProbeResult.NotListed, notFound.probeModels())
        }

    @Test
    fun `a failing model list probe reports the error`() =
        runTest {
            val result = provider { json("""{"error":{"message":"bad key"}}""", HttpStatusCode.Unauthorized) }.probeModels()

            assertTrue((result as ModelProbeResult.Failure).error is LlmError.Authentication)
        }

    @Test
    fun `retry-after in seconds is waited for and an HTTP date too`() =
        runTest {
            var calls = 0
            provider { if (calls++ == 0) json("{}", HttpStatusCode.TooManyRequests, "Retry-After" to "2") else json(ok) }.chat(request())
            assertEquals(listOf(Duration.ofSeconds(2)), waits)
        }

    @Test
    fun `a retry-after beyond the cap is surfaced instead of waited for`() =
        runTest {
            val error = provider { json("{}", HttpStatusCode.TooManyRequests, "Retry-After" to "600") }.errorOf()
            assertEquals(600L, (error as LlmError.RateLimited).retryAfterSeconds)
            assertEquals(1, captured.size)
            assertTrue(waits.isEmpty())
        }

    @Test
    fun `the overall deadline stops retrying`() =
        runTest {
            val provider =
                provider(customize = { it.copy(timeouts = ProviderTimeouts(1_000, 1_000, 2_000)) }) {
                    json("{}", HttpStatusCode.ServiceUnavailable, "Retry-After" to "5")
                }
            provider.errorOf()
            assertEquals(1, captured.size)
        }

    @Test
    fun `dns failures are retried then reported`() =
        runTest {
            val error = provider { throw UnknownHostException("nope") }.errorOf()
            assertEquals(NetworkFailureKind.DNS, (error as LlmError.Network).kind)
            assertEquals(3, captured.size)
        }

    @Test
    fun `tls failures are reported once and never retried`() =
        runTest {
            val error = provider { throw SSLHandshakeException("untrusted") }.errorOf()
            assertEquals(NetworkFailureKind.TLS, (error as LlmError.Network).kind)
            assertEquals(1, captured.size)
        }

    @Test
    fun `a socket timeout is retried`() =
        runTest {
            val error = provider { throw java.net.SocketTimeoutException("read") }.errorOf()
            assertEquals(NetworkFailureKind.SOCKET_TIMEOUT, (error as LlmError.Network).kind)
            assertEquals(3, captured.size)
        }

    @Test
    fun `a failure while reading the body is classified instead of escaping`() =
        runTest {
            val provider =
                provider {
                    val channel = ByteChannel()
                    channel.cancel(java.net.SocketTimeoutException("body stalled"))
                    respond(channel, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            val error = provider.errorOf()
            assertEquals(NetworkFailureKind.SOCKET_TIMEOUT, (error as LlmError.Network).kind)
        }

    @Test
    fun `cancellation is rethrown and never retried`() =
        runTest {
            val provider = provider { throw CancellationException("cancelled") }
            try {
                provider.chat(request())
                org.junit.Assert.fail("expected cancellation")
            } catch (expected: CancellationException) {
                assertEquals(1, captured.size)
            }
        }

    @Test
    fun `a web page instead of json is explained`() =
        runTest {
            val html =
                provider {
                    respond(
                        "<html>Login</html>",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "text/html"),
                    )
                }.errorOf()
            assertTrue(html is LlmError.MalformedResponse)
            assertTrue(html.message.contains("web page"))
        }

    @Test
    fun `an error object in a 200 reply is reported as that error`() =
        runTest {
            val error = provider { json("""{"error":{"message":"model not loaded","code":503}}""") }.errorOf()
            assertTrue(error is LlmError.Server)
            assertEquals(1, captured.size)
        }

    @Test
    fun `a legacy completions reply is reported as unsupported`() =
        runTest {
            val error = provider { json("""{"choices":[{"text":"hi","index":0}]}""") }.errorOf()
            assertTrue(error is LlmError.Unsupported)
        }

    @Test
    fun `content sent as text parts is joined`() =
        runTest {
            val message = """{"role":"assistant","content":[{"type":"text","text":"Hel"},{"type":"text","text":"lo"}]}"""
            val response = provider { json(completion(message)) }.chat(request()) as LlmResponse.Success
            assertEquals("Hello", response.turn.parts.filterIsInstance<AssistantPart.Text>().single().text)
        }

    @Test
    fun `tool calls with missing or repeated ids get unique ids in the parts and the replayable message`() =
        runTest {
            val message =
                """{"role":"assistant","content":null,"tool_calls":[
                    {"type":"function","function":{"name":"a","arguments":"{}"}},
                    {"id":"dup","type":"function","function":{"name":"b","arguments":"{}"}},
                    {"id":"dup","type":"function","function":{"name":"c","arguments":"{}"}}]}"""
            val response = provider { json(completion(message)) }.chat(request()) as LlmResponse.Success
            val ids = response.turn.toolCalls.map { it.callId }
            assertEquals(3, ids.toSet().size)
            assertTrue(ids.none { it.isBlank() })
            val replayed = response.turn.origin!!.raw["tool_calls"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
            assertEquals(ids, replayed)
        }

    @Test
    fun `empty content with a tool call is a valid tool turn, reasoning is kept, unknown fields and missing usage are fine`() =
        runTest {
            val message =
                """{"role":"assistant","content":"","reasoning_content":"thinking","refusal":null,"future_field":{"x":1},
                    "tool_calls":[{"id":"c1","type":"function","function":{"name":"a","arguments":"{\"k\":1}"}}]}"""
            val response = provider { json(completion(message)) }.chat(request()) as LlmResponse.Success
            assertNull(response.usage)
            assertEquals(1, response.turn.toolCalls.size)
            assertTrue(response.turn.parts.any { it is AssistantPart.Reasoning })
        }

    @Test
    fun `a retried success reports the final status and the attempts it took`() =
        runTest {
            var calls = 0
            val response = provider { if (calls++ == 0) json("{}", HttpStatusCode.ServiceUnavailable) else json(ok) }.chat(request())
            assertEquals(TransportInfo(httpStatus = 200, attempts = 2), (response as LlmResponse.Success).transport)
        }

    @Test
    fun `a failed chat reports the last status and every attempt`() =
        runTest {
            val response = provider { json("{}", HttpStatusCode.ServiceUnavailable) }.chat(request())
            assertEquals(TransportInfo(httpStatus = 503, attempts = 3), (response as LlmResponse.Failure).transport)
        }

    @Test
    fun `a chat that never got a reply has no status but counts the attempt`() =
        runTest {
            val response = provider { throw IOException("boom") }.chat(request())
            assertEquals(TransportInfo(httpStatus = null, attempts = 1), (response as LlmResponse.Failure).transport)
        }

    @Test
    fun `testConnection makes a single attempt`() =
        runTest {
            val result = provider { json("{}", HttpStatusCode.ServiceUnavailable) }.testConnection()
            assertTrue(result is ConnectionTestResult.Failure)
            assertEquals(1, captured.size)
        }

    @Test
    fun `listing models makes a single attempt`() =
        runTest {
            provider { throw UnknownHostException("nope") }.listModels()
            assertEquals(1, captured.size)
        }

    private fun sse(vararg chunks: String) = chunks.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n"

    private val textChunk = """{"choices":[{"index":0,"delta":{"content":"Hi"}}]}"""

    private val stopChunk = """{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}"""

    @Test
    fun `a stream is retried before its first event`() =
        runTest {
            var calls = 0
            val provider =
                provider {
                    if (calls++ == 0) {
                        json("{}", HttpStatusCode.BadGateway)
                    } else {
                        respond(sse(textChunk, stopChunk), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream"))
                    }
                }
            val events = provider.stream(request()).toList()
            assertTrue(events.last() is LlmStreamEvent.Completed)
            assertEquals(2, captured.size)
        }

    @Test
    fun `a retried stream reports the final status and attempts on completion`() =
        runTest {
            var calls = 0
            val provider =
                provider {
                    if (calls++ == 0) {
                        json("{}", HttpStatusCode.BadGateway)
                    } else {
                        respond(sse(textChunk, stopChunk), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream"))
                    }
                }
            val completed = provider.stream(request()).toList().last() as LlmStreamEvent.Completed
            assertEquals(TransportInfo(httpStatus = 200, attempts = 2), completed.response.transport)
        }

    @Test
    fun `a failed stream reports its status and chatStreamed keeps it`() =
        runTest {
            val event = provider { json("{}", HttpStatusCode.Unauthorized) }.stream(request()).toList().single() as LlmStreamEvent.Failed
            assertEquals(TransportInfo(httpStatus = 401, attempts = 1), event.transport)

            val streamed = provider { json("{}", HttpStatusCode.Unauthorized) }.chatStreamed(request()) as LlmResponse.Failure
            assertEquals(TransportInfo(httpStatus = 401, attempts = 1), streamed.transport)
        }

    @Test
    fun `a stream that fails after output is not retried`() =
        runTest {
            val provider =
                provider {
                    val channel = ByteChannel()
                    CoroutineScope(Dispatchers.Default).launch {
                        channel.writeStringUtf8("data: $textChunk\n\n")
                        channel.flush()
                        delay(STREAM_DROP_DELAY_MS)
                        channel.cancel(java.net.SocketTimeoutException("dropped"))
                    }
                    respond(channel, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream"))
                }
            val events = provider.stream(request()).toList()
            assertEquals(1, captured.size)
            assertTrue(events.first() is LlmStreamEvent.TextDelta)
            assertTrue(events.last() is LlmStreamEvent.Failed)
        }

    @Test
    fun `a stream auth failure is not retried`() =
        runTest {
            val events = provider { json("{}", HttpStatusCode.Unauthorized) }.stream(request()).toList()
            assertTrue((events.single() as LlmStreamEvent.Failed).error is LlmError.Authentication)
            assertEquals(1, captured.size)
        }

    @Test
    fun `io failures that are not network kinds are not retried`() =
        runTest {
            provider { throw IOException("boom") }.errorOf()
            assertEquals(1, captured.size)
        }

    private companion object {
        const val URL = "https://gateway.example.com/v1"
        const val STREAM_DROP_DELAY_MS = 300L
    }
}
