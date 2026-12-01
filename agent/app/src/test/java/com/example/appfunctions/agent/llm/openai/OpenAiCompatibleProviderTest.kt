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
import com.example.appfunctions.agent.domain.ToolOutputImage
import com.example.appfunctions.agent.domain.tools.ToolNamingPolicy
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.domain.tools.aliasOf
import com.example.appfunctions.agent.domain.tools.toolSetOf
import com.example.appfunctions.agent.llm.configuration.AuthHeader
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderTimeouts
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.configuration.TokenLimitParameter
import com.example.appfunctions.agent.llm.configuration.ToolCallingMode
import com.example.appfunctions.agent.llm.configuration.ToolCallingSettings
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConnectionTestResult
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.FinishReason
import com.example.appfunctions.agent.llm.core.GenerationOptions
import com.example.appfunctions.agent.llm.core.GenerationParameter
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.LlmRequest
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.core.LlmStreamEvent
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.llm.core.ModelInfo
import com.example.appfunctions.agent.llm.core.ReasoningEffort
import com.example.appfunctions.agent.llm.core.ToolResult
import com.example.appfunctions.agent.llm.core.resolveDefaultModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException

class OpenAiCompatibleProviderTest {
    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
    }

    private val captured = mutableListOf<HttpRequestData>()

    private fun provider(
        baseUrl: String = OPENAI_URL,
        apiKey: String? = "sk-test",
        defaultModel: String? = null,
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
                install(HttpTimeout)
            }
        val profile =
            customize(
                ProviderProfile(
                    id = "p1",
                    displayName = "Test",
                    providerType = LlmProviderName.OPENAI_COMPATIBLE,
                    baseUrl = baseUrl,
                    modelId = defaultModel,
                ),
            )
        return OpenAiCompatibleProvider(
            ProviderConfiguration.OpenAiCompatible(profile, baseUrl, apiKey?.let(::Secret)),
            client,
            OpenAiToolRenderer(),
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
                append("Content-Type", "application/json")
                headers.forEach { (name, value) -> append(name, value) }
            },
    )

    private suspend inline fun <reified T : Throwable> assertFailsWith(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected ${T::class.simpleName}")
        } catch (e: Throwable) {
            if (e !is T) throw e
        }
    }

    private fun completion(
        message: String,
        finishReason: String = "stop",
    ) =
        """{"id":"c1","choices":[{"index":0,"message":$message,"finish_reason":"$finishReason"}],"usage":{"prompt_tokens":3,"completion_tokens":4,"total_tokens":7}}"""

    private val textCompletion = completion("""{"role":"assistant","content":"Hello"}""")

    private fun request(
        model: String = "gpt-4o",
        conversation: List<ConversationItem> = listOf(ConversationItem.UserMessage("hi")),
        tools: List<AppFunctionMetadata> = emptyList(),
        options: GenerationOptions = GenerationOptions(),
    ) = LlmRequest(model, "system prompt", conversation, toolSetOf(tools, ToolNamingPolicy.OPENAI_COMPATIBLE), options)

    private fun body(index: Int = captured.lastIndex): JsonObject =
        Json.parseToJsonElement((captured[index].body as TextContent).text).jsonObject

    private fun tool(
        id: String,
        packageName: String = "com.example.notes",
    ): AppFunctionMetadata {
        val components = AppFunctionComponentsMetadata()
        val tool = mockk<AppFunctionMetadata>(relaxed = true)
        every { tool.packageName } returns packageName
        every { tool.id } returns id
        every { tool.name } returns AppFunctionName(packageName, id)
        every { tool.parameters } returns emptyList()
        every { tool.components } returns components
        every { tool.packageMetadata } returns AppFunctionPackageMetadata(packageName, components)
        return tool
    }

    @Test
    fun `profile timeouts are applied to each request`() =
        runTest {
            val timeouts = ProviderTimeouts(connectMillis = 1_000, readMillis = 2_000, requestMillis = 3_000)
            val provider = provider(customize = { it.copy(timeouts = timeouts) }) { json(textCompletion) }

            provider.chat(request())

            val config = captured.single().getCapabilityOrNull(HttpTimeoutCapability)
            assertEquals(1_000L, config?.connectTimeoutMillis)
            assertEquals(2_000L, config?.socketTimeoutMillis)
            assertEquals(3_000L, config?.requestTimeoutMillis)
        }

    @Test
    fun `custom headers are sent and cannot replace the credential`() =
        runTest {
            val headers = mapOf("X-Org" to "acme", "Authorization" to "Bearer stolen", "x-api-key" to "stolen")
            val provider = provider(customize = { it.copy(customHeaders = headers) }) { json(textCompletion) }

            provider.chat(request())

            val sent = captured.single().headers
            assertEquals("acme", sent["X-Org"])
            assertEquals(listOf("Bearer sk-test"), sent.getAll(HttpHeaders.Authorization))
            assertNull(sent["x-api-key"])
        }

    @Test
    fun `named auth header carries the bare credential instead of a bearer token`() =
        runTest {
            val provider = provider(customize = { it.copy(authHeader = AuthHeader.Named("api-key")) }) { json(textCompletion) }

            provider.chat(request())

            val sent = captured.single().headers
            assertEquals("sk-test", sent["api-key"])
            assertNull(sent[HttpHeaders.Authorization])
        }

    @Test
    fun `no credential sends no auth header`() =
        runTest {
            val provider = provider(baseUrl = "http://localhost:11434/v1", apiKey = null) { json(textCompletion) }

            provider.chat(request(model = "llama3"))

            assertNull(captured.single().headers[HttpHeaders.Authorization])
        }

    @Test
    fun `extra body fields are added but never override what the request sets`() =
        runTest {
            val extra =
                buildJsonObject {
                    put("top_k", JsonPrimitive(40))
                    put("model", JsonPrimitive("evil"))
                    put("stream", JsonPrimitive(true))
                    put("temperature", JsonPrimitive(1.9))
                }
            val provider = provider(customize = { it.copy(extraBody = extra) }) { json(textCompletion) }

            provider.chat(request(options = GenerationOptions(temperature = 0.2)))

            val body = body()
            assertEquals(40, body["top_k"]!!.jsonPrimitive.int)
            assertEquals("gpt-4o", body["model"]!!.jsonPrimitive.content)
            assertFalse("stream" in body)
            assertEquals(0.2, body["temperature"]!!.jsonPrimitive.content.toDouble(), 0.0)
        }

    @Test
    fun `token limit parameter override renames the output limit field`() =
        runTest {
            val options = GenerationOptions(maxOutputTokens = 50)

            provider(customize = { it.copy(tokenLimitParameter = TokenLimitParameter.MAX_TOKENS) }) { json(textCompletion) }
                .chat(request(options = options))
            assertEquals(50, body()["max_tokens"]!!.jsonPrimitive.int)
            assertFalse("max_completion_tokens" in body())

            provider(
                baseUrl = "http://localhost:11434/v1",
                customize = { it.copy(tokenLimitParameter = TokenLimitParameter.MAX_COMPLETION_TOKENS) },
            ) { json(textCompletion) }.chat(request(model = "llama3", options = options))
            assertEquals(50, body()["max_completion_tokens"]!!.jsonPrimitive.int)
            assertFalse("max_tokens" in body())
        }

    @Test
    fun `auto token limit keeps the endpoint default`() =
        runTest {
            provider { json(textCompletion) }.chat(request(options = GenerationOptions(maxOutputTokens = 50)))
            assertEquals(50, body()["max_completion_tokens"]!!.jsonPrimitive.int)
        }

    @Test
    fun `turning tool calling off sends no tools and reports it unsupported`() =
        runTest {
            val provider =
                provider(customize = { it.copy(toolCalling = ToolCallingSettings(ToolCallingMode.DISABLED)) }) { json(textCompletion) }

            provider.chat(request(tools = listOf(tool("note")), options = GenerationOptions(parallelToolCalls = true)))

            val body = body()
            assertFalse("tools" in body)
            assertFalse("parallel_tool_calls" in body)
            assertFalse(provider.capabilitiesFor("gpt-4o").toolCalling is com.example.appfunctions.agent.llm.core.Support.Supported)
        }

    @Test
    fun `context window hint is surfaced in the capabilities`() {
        val provider = provider(customize = { it.copy(contextWindowHint = 32_000) }) { json(textCompletion) }
        assertEquals(32_000, provider.capabilitiesFor("gpt-4o").contextWindowTokens)
    }

    @Test
    fun `reasoning model gets max_completion_tokens and effort but no sampling parameters`() =
        runTest {
            val provider = provider { json(textCompletion) }

            val response =
                provider.chat(
                    request(
                        model = "o3",
                        options =
                            GenerationOptions(
                                temperature = 0.2,
                                topP = 0.9,
                                maxOutputTokens = 100,
                                reasoningEffort = ReasoningEffort.HIGH,
                            ),
                    ),
                )

            val body = body()
            assertFalse("temperature" in body)
            assertFalse("top_p" in body)
            assertFalse("max_tokens" in body)
            assertEquals(100, body["max_completion_tokens"]!!.jsonPrimitive.int)
            assertEquals("high", body["reasoning_effort"]!!.jsonPrimitive.content)
            val warnings = (response as LlmResponse.Success).warnings.map { it.parameter }
            assertEquals(setOf(GenerationParameter.TEMPERATURE, GenerationParameter.TOP_P), warnings.toSet())
        }

    @Test
    fun `non reasoning OpenAI model sends the sampling parameters that were set`() =
        runTest {
            val provider = provider { json(textCompletion) }

            provider.chat(request(options = GenerationOptions(temperature = 0.2, topP = 0.9, reasoningEffort = ReasoningEffort.LOW)))

            val body = body()
            assertEquals(0.2, body["temperature"]!!.jsonPrimitive.content.toDouble(), 0.0)
            assertEquals(0.9, body["top_p"]!!.jsonPrimitive.content.toDouble(), 0.0)
            assertFalse("reasoning_effort" in body)
        }

    @Test
    fun `custom endpoint sends only what the caller set and names the limit max_tokens`() =
        runTest {
            val provider = provider(baseUrl = "http://localhost:11434/v1", apiKey = null) { json(textCompletion) }

            provider.chat(request(model = "llama3"))
            assertEquals(setOf("model", "messages"), body().keys)

            provider.chat(request(model = "llama3", options = GenerationOptions(maxOutputTokens = 64, temperature = 0.5)))
            val body = body()
            assertEquals(64, body["max_tokens"]!!.jsonPrimitive.int)
            assertFalse("max_completion_tokens" in body)
            assertEquals(0.5, body["temperature"]!!.jsonPrimitive.content.toDouble(), 0.0)
        }

    @Test
    fun `parallel_tool_calls is only sent together with tools`() =
        runTest {
            val provider = provider { json(textCompletion) }
            val options = GenerationOptions(parallelToolCalls = true)

            provider.chat(request(options = options))
            assertFalse("parallel_tool_calls" in body())

            provider.chat(request(tools = listOf(tool("createNote")), options = options))
            assertTrue(body()["parallel_tool_calls"]!!.jsonPrimitive.content.toBoolean())
        }

    @Test
    fun `authorization header is sent only when an API key is configured`() =
        runTest {
            provider(apiKey = "sk-secret") { json(textCompletion) }.chat(request())
            provider(baseUrl = "http://localhost:1234/v1", apiKey = null) { json(textCompletion) }.chat(request(model = "m"))

            assertEquals("Bearer sk-secret", captured[0].headers[HttpHeaders.Authorization])
            assertNull(captured[1].headers[HttpHeaders.Authorization])
            assertEquals("https://api.openai.com/v1/chat/completions", captured[0].url.toString())
        }

    @Test
    fun `earlier exchanges are left out of a request over the context limit and the model is told`() =
        runTest {
            val conversation =
                listOf(
                    ConversationItem.UserMessage("old question ".repeat(20)),
                    ConversationItem.AssistantTurn(listOf(AssistantPart.Text("old answer ".repeat(20)))),
                    ConversationItem.UserMessage("new question"),
                )
            provider { json(textCompletion) }.chat(request(conversation = conversation).copy(maxContextChars = 200))

            val messages = body()["messages"]!!.jsonArray
            assertEquals(2, messages.size)
            assertEquals("new question", messages[1].jsonObject["content"]!!.jsonPrimitive.content)
            assertTrue(messages[0].jsonObject["content"]!!.jsonPrimitive.content.contains("left out to fit the context limit"))
        }

    @Test
    fun `a request whose current exchange alone is over the limit is refused without being sent`() =
        runTest {
            val response =
                provider { json(textCompletion) }.chat(
                    request(conversation = listOf(ConversationItem.UserMessage("x".repeat(500)))).copy(maxContextChars = 100),
                )

            assertTrue((response as LlmResponse.Failure).error is LlmError.InvalidRequest)
            assertEquals(0, captured.size)
        }

    @Test
    fun `system prompt and user message are sent as messages`() =
        runTest {
            provider { json(textCompletion) }.chat(request())

            val messages = body()["messages"]!!.jsonArray
            assertEquals("system", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
            assertEquals("system prompt", messages[0].jsonObject["content"]!!.jsonPrimitive.content)
            assertEquals("user", messages[1].jsonObject["role"]!!.jsonPrimitive.content)
        }

    @Test
    fun `multiple tool calls in one response are parsed and resolved to their functions`() =
        runTest {
            val create = tool("com.example.notes.NoteFunctions#createNote")
            val delete = tool("com.example.notes.NoteFunctions#deleteNote")
            val createName = aliasOf(create, ToolNamingPolicy.OPENAI_COMPATIBLE)
            val deleteName = aliasOf(delete, ToolNamingPolicy.OPENAI_COMPATIBLE)
            val message =
                """{"role":"assistant","content":null,"tool_calls":[
                    {"id":"call_a","type":"function","function":{"name":"$createName","arguments":"{\"title\":\"x\"}"}},
                    {"id":"call_b","type":"function","function":{"name":"$deleteName","arguments":""}},
                    {"id":"call_c","type":"function","function":{"name":"mystery","arguments":"{}"}}]}"""
            val provider = provider { json(completion(message, "tool_calls")) }

            val response = provider.chat(request(tools = listOf(create, delete))) as LlmResponse.Success

            assertEquals(FinishReason.TOOL_CALLS, response.finishReason)
            val calls = response.turn.toolCalls
            assertEquals(listOf("call_a", "call_b", "call_c"), calls.map { it.callId })
            assertEquals("com.example.notes.NoteFunctions#createNote", calls[0].functionId)
            assertEquals("""{"title":"x"}""", calls[0].rawArguments)
            assertEquals("com.example.notes.NoteFunctions#deleteNote", calls[1].functionId)
            assertNull(calls[2].functionId)
            assertEquals("mystery", calls[2].wireName)
            assertEquals(7, response.usage?.totalTokens)
        }

    @Test
    fun `two apps exposing the same function id are declared under distinct names and resolve to their own package`() =
        runTest {
            val notes = tool("com.example.shared.Svc#send", packageName = "com.example.notes")
            val chat = tool("com.example.shared.Svc#send", packageName = "com.example.chat")
            val toolSet = toolSetOf(listOf(notes, chat), ToolNamingPolicy.OPENAI_COMPATIBLE)
            val notesName = toolSet.registry.aliasFor(ToolRef("com.example.notes", notes.id))!!
            val chatName = toolSet.registry.aliasFor(ToolRef("com.example.chat", chat.id))!!
            val message =
                """{"role":"assistant","content":null,"tool_calls":[
                    {"id":"call_a","type":"function","function":{"name":"$notesName","arguments":"{}"}},
                    {"id":"call_b","type":"function","function":{"name":"$chatName","arguments":"{}"}}]}"""
            val provider = provider { json(completion(message, "tool_calls")) }

            val response = provider.chat(request().copy(toolSet = toolSet)) as LlmResponse.Success

            assertNotEquals(notesName, chatName)
            val declared = body()["tools"]!!.jsonArray.map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }
            assertEquals(setOf(notesName, chatName), declared.toSet())
            assertEquals(
                listOf("com.example.notes", "com.example.chat"),
                response.turn.toolCalls.map { it.packageName },
            )
        }

    @Test
    fun `a name that is not a declared alias never resolves to a function`() =
        runTest {
            val create = tool("com.example.notes.NoteFunctions#createNote")
            val message =
                """{"role":"assistant","content":null,"tool_calls":[
                    {"id":"call_a","type":"function","function":{"name":"com.example.notes/com.example.notes.NoteFunctions#createNote","arguments":"{}"}},
                    {"id":"call_b","type":"function","function":{"name":"COM_EXAMPLE_NOTES_NOTEFUNCTIONS_CREATENOTE","arguments":"{}"}}]}"""
            val provider = provider { json(completion(message, "tool_calls")) }

            val response = provider.chat(request(tools = listOf(create))) as LlmResponse.Success

            assertTrue(response.turn.toolCalls.all { it.functionId == null && it.packageName == null })
        }

    @Test
    fun `strict tool schemas are supported only when the profile turns them on`() {
        val off = provider { json(textCompletion) }
        val on = provider(customize = { it.copy(toolCalling = ToolCallingSettings(strictSchemas = true)) }) { json(textCompletion) }

        assertFalse(off.capabilitiesFor("gpt-4o").strictToolSchemas is com.example.appfunctions.agent.llm.core.Support.Supported)
        assertTrue(on.capabilitiesFor("gpt-4o").strictToolSchemas is com.example.appfunctions.agent.llm.core.Support.Supported)
    }

    @Test
    fun `only the tools marked strict are sent with strict true and their schemas closed`() =
        runTest {
            val strictTool = tool("com.example.notes.NoteFunctions#createNote")
            val plainTool = tool("com.example.notes.NoteFunctions#deleteNote")
            val toolSet = toolSetOf(listOf(strictTool, plainTool), ToolNamingPolicy.OPENAI_COMPATIBLE)
            val marked = toolSet.copy(strictEligible = setOf(ToolRef("com.example.notes", strictTool.id)))
            val provider = provider { json(textCompletion) }

            provider.chat(request().copy(toolSet = marked))

            val functions = body()["tools"]!!.jsonArray.map { it.jsonObject["function"]!!.jsonObject }
            val byName = functions.associateBy { it["name"]!!.jsonPrimitive.content }
            val strict = byName.getValue(aliasOf(strictTool, ToolNamingPolicy.OPENAI_COMPATIBLE))
            val plain = byName.getValue(aliasOf(plainTool, ToolNamingPolicy.OPENAI_COMPATIBLE))
            assertEquals(true, strict["strict"]!!.jsonPrimitive.boolean)
            assertEquals(false, strict["parameters"]!!.jsonObject["additionalProperties"]!!.jsonPrimitive.boolean)
            assertFalse("strict" in plain)
        }

    @Test
    fun `the size of a declaration is what the request carries for it`() =
        runTest {
            val create = tool("com.example.notes.NoteFunctions#createNote")
            val declaration = toolSetOf(listOf(create), ToolNamingPolicy.OPENAI_COMPATIBLE).registry.declarations.single()
            val provider = provider { json(textCompletion) }

            provider.chat(request(tools = listOf(create)))

            val sent = body()["tools"]!!.jsonArray.single().toString()
            assertEquals(sent.length, provider.toolDeclarationSize(declaration))
            assertTrue(provider.toolDeclarationSize(declaration, strict = true) > sent.length)
        }

    @Test
    fun `tool names stay within 64 characters of the allowed charset`() =
        runTest {
            val long =
                tool("com.example.very.long.package.name.that.keeps.going.on.and.on.NoteFunctionsService#createNoteWithAVeryLongName")
            provider { json(textCompletion) }.chat(request(tools = listOf(long)))

            val name = body()["tools"]!!.jsonArray[0].jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content
            assertTrue(name.length <= 64)
            assertTrue(name.matches(Regex("[a-zA-Z0-9_-]+")))
        }

    @Test
    fun `an assistant message of the same provider is replayed verbatim including reasoning`() =
        runTest {
            val message =
                """{"role":"assistant","content":"Hi","reasoning_content":"thinking...","provider_extra":{"k":1},"refusal":null,"annotations":[]}"""
            val provider = provider { json(completion(message)) }

            val first = provider.chat(request()) as LlmResponse.Success
            provider.chat(
                request(
                    conversation =
                        listOf(
                            ConversationItem.UserMessage("hi"),
                            first.turn,
                            ConversationItem.UserMessage("again"),
                        ),
                ),
            )

            val replayed = body()["messages"]!!.jsonArray[2].jsonObject
            assertEquals("thinking...", replayed["reasoning_content"]!!.jsonPrimitive.content)
            assertEquals(1, replayed["provider_extra"]!!.jsonObject["k"]!!.jsonPrimitive.int)
            assertFalse("refusal" in replayed)
            assertFalse("annotations" in replayed)
        }

    @Test
    fun `a produced assistant turn records the profile that produced it`() =
        runTest {
            val first = provider { json(textCompletion) }.chat(request()) as LlmResponse.Success

            assertEquals("p1", first.turn.origin?.profileId)
        }

    @Test
    fun `an assistant message of another profile of the same type is not replayed verbatim`() =
        runTest {
            val message = """{"role":"assistant","content":"Hi","reasoning_content":"server A thinking","provider_extra":{"k":1}}"""
            val fromOtherServer =
                (
                    provider(customize = {
                        it.copy(id = "other")
                    }) { json(completion(message)) }.chat(request()) as LlmResponse.Success
                ).turn
            assertEquals("other", fromOtherServer.origin?.profileId)

            provider { json(textCompletion) }.chat(
                request(conversation = listOf(ConversationItem.UserMessage("hi"), fromOtherServer, ConversationItem.UserMessage("again"))),
            )

            val rendered = body()["messages"]!!.jsonArray[2].jsonObject
            assertEquals("Hi", rendered["content"]!!.jsonPrimitive.content)
            assertFalse("reasoning_content" in rendered)
            assertFalse("provider_extra" in rendered)
        }

    @Test
    fun `an assistant message saved before profiles existed is still replayed verbatim`() =
        runTest {
            val legacy =
                ConversationItem.AssistantTurn(
                    parts = listOf(AssistantPart.Text("Hi")),
                    origin =
                        com.example.appfunctions.agent.llm.core.ProviderOrigin(
                            LlmProviderName.OPENAI_COMPATIBLE,
                            "gpt-4o",
                            buildJsonObject {
                                put("role", JsonPrimitive("assistant"))
                                put("content", JsonPrimitive("Hi"))
                                put("reasoning_content", JsonPrimitive("kept"))
                            },
                        ),
                )

            provider { json(textCompletion) }.chat(
                request(conversation = listOf(ConversationItem.UserMessage("hi"), legacy, ConversationItem.UserMessage("again"))),
            )

            assertEquals("kept", body()["messages"]!!.jsonArray[2].jsonObject["reasoning_content"]!!.jsonPrimitive.content)
        }

    @Test
    fun `an assistant turn of another provider is rendered from its neutral parts`() =
        runTest {
            val gemini =
                ConversationItem.AssistantTurn(
                    parts =
                        listOf(
                            AssistantPart.Text("Calling"),
                            AssistantPart.ToolCall("c1", "notes_createNote", """{"a":1}""", "com.example.notes", "createNote"),
                        ),
                    origin =
                        com.example.appfunctions.agent.llm.core.ProviderOrigin(
                            LlmProviderName.GEMINI,
                            "gemini-x",
                            buildJsonObject { put("interaction_id", JsonPrimitive("i1")) },
                        ),
                )
            val results = ConversationItem.ToolResults(listOf(ToolResult("c1", "notes_createNote", "createNote", "done")))
            provider { json(textCompletion) }.chat(
                request(conversation = listOf(ConversationItem.UserMessage("hi"), gemini, results, ConversationItem.UserMessage("next"))),
            )

            val messages = body()["messages"]!!.jsonArray.map { it.jsonObject }
            val assistant = messages[2]
            assertEquals("Calling", assistant["content"]!!.jsonPrimitive.content)
            val call = assistant["tool_calls"]!!.jsonArray[0].jsonObject
            val sentId = call["id"]!!.jsonPrimitive.content
            assertTrue("a foreign id is not sent on", sentId != "c1")
            assertEquals("""{"a":1}""", call["function"]!!.jsonObject["arguments"]!!.jsonPrimitive.content)
            assertEquals("tool", messages[3]["role"]!!.jsonPrimitive.content)
            assertEquals(sentId, messages[3]["tool_call_id"]!!.jsonPrimitive.content)
        }

    @Test
    fun `the calls of a turn from this profile keep their own ids`() =
        runTest {
            val own =
                ConversationItem.AssistantTurn(
                    parts = listOf(AssistantPart.ToolCall("call_abc", "notes_createNote", "{}", "com.example.notes", "createNote")),
                    origin =
                        com.example.appfunctions.agent.llm.core.ProviderOrigin(
                            LlmProviderName.OPENAI_COMPATIBLE,
                            "gpt-4o",
                            buildJsonObject {
                                put("role", JsonPrimitive("assistant"))
                                put(
                                    "tool_calls",
                                    JsonArray(
                                        listOf(
                                            buildJsonObject {
                                                put("id", JsonPrimitive("call_abc"))
                                                put("type", JsonPrimitive("function"))
                                                put(
                                                    "function",
                                                    buildJsonObject {
                                                        put("name", JsonPrimitive("notes_createNote"))
                                                        put("arguments", JsonPrimitive("{}"))
                                                    },
                                                )
                                            },
                                        ),
                                    ),
                                )
                            },
                            profileId = "p1",
                        ),
                )
            val results = ConversationItem.ToolResults(listOf(ToolResult("call_abc", "notes_createNote", "createNote", "done")))
            provider { json(textCompletion) }.chat(
                request(conversation = listOf(ConversationItem.UserMessage("hi"), own, results, ConversationItem.UserMessage("next"))),
            )

            val messages = body()["messages"]!!.jsonArray.map { it.jsonObject }
            assertEquals("call_abc", messages[2]["tool_calls"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content)
            assertEquals("call_abc", messages[3]["tool_call_id"]!!.jsonPrimitive.content)
        }

    @Test
    fun `foreign calls with the same id in two turns are paired with their own results`() =
        runTest {
            fun turn() = ConversationItem.AssistantTurn(listOf(AssistantPart.ToolCall("same", "t", "{}", "p", "f")))

            fun result(text: String) = ConversationItem.ToolResults(listOf(ToolResult("same", "t", "f", text)))
            provider { json(textCompletion) }.chat(
                request(
                    conversation =
                        listOf(
                            ConversationItem.UserMessage("hi"),
                            turn(),
                            result("first"),
                            turn(),
                            result("second"),
                            ConversationItem.UserMessage("next"),
                        ),
                ),
            )

            val messages = body()["messages"]!!.jsonArray.map { it.jsonObject }
            val calls =
                messages.filter { it["role"]!!.jsonPrimitive.content == "assistant" }
                    .map { it["tool_calls"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content }
            val answers =
                messages.filter { it["role"]!!.jsonPrimitive.content == "tool" }
                    .map { it["tool_call_id"]!!.jsonPrimitive.content }
            assertEquals(2, calls.distinct().size)
            assertEquals(calls, answers)
        }

    @Test
    fun `images in tool results are replaced by notes because tool messages are text only`() =
        runTest {
            val assistant =
                ConversationItem.AssistantTurn(listOf(AssistantPart.ToolCall("c1", "t", "{}", "p", "f")))
            val results =
                ConversationItem.ToolResults(
                    listOf(
                        ToolResult(
                            callId = "c1",
                            wireName = "t",
                            functionId = "f",
                            result = "ok",
                            imageCount = 1,
                            images = listOf(ToolOutputImage("image/png", byteArrayOf(1, 2))),
                        ),
                    ),
                )
            provider { json(textCompletion) }.chat(request(conversation = listOf(ConversationItem.UserMessage("hi"), assistant, results)))

            val tool = body()["messages"]!!.jsonArray.map { it.jsonObject }.single { it["role"]!!.jsonPrimitive.content == "tool" }
            val content = tool["content"]!!.jsonPrimitive.content
            assertTrue(content.startsWith("ok"))
            assertTrue(content.contains("image/png was not attached"))
        }

    @Test
    fun `a tool call without a result gets a synthetic answer so the server accepts the transcript`() =
        runTest {
            val assistant = ConversationItem.AssistantTurn(listOf(AssistantPart.ToolCall("lost", "t", "{}", "p", "f")))
            provider { json(textCompletion) }.chat(
                request(conversation = listOf(ConversationItem.UserMessage("hi"), assistant, ConversationItem.UserMessage("never mind"))),
            )

            val messages = body()["messages"]!!.jsonArray.map { it.jsonObject }
            assertEquals(listOf("system", "user", "assistant", "tool", "user"), messages.map { it["role"]!!.jsonPrimitive.content })
            assertEquals(
                messages[2]["tool_calls"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content,
                messages[3]["tool_call_id"]!!.jsonPrimitive.content,
            )
        }

    @Test
    fun `http failures map to typed errors`() =
        runTest {
            suspend fun errorFor(
                status: HttpStatusCode,
                body: String = """{"error":{"message":"nope"}}""",
                vararg headers: Pair<String, String>,
            ): LlmError = (provider { json(body, status, *headers) }.chat(request()) as LlmResponse.Failure).error

            assertTrue(errorFor(HttpStatusCode.Unauthorized) is LlmError.Authentication)
            assertEquals(
                LlmError.RateLimited(errorFor(HttpStatusCode.TooManyRequests, headers = arrayOf("Retry-After" to "7")).message, 7),
                errorFor(HttpStatusCode.TooManyRequests, headers = arrayOf("Retry-After" to "7")),
            )
            assertEquals(503, (errorFor(HttpStatusCode.ServiceUnavailable) as LlmError.Server).status)
            val invalid = errorFor(HttpStatusCode.BadRequest)
            assertTrue(invalid is LlmError.InvalidRequest)
            assertTrue(invalid.message.contains("nope"))
        }

    @Test
    fun `a failed connection is a network error`() =
        runTest {
            val response = provider { throw IOException("connection reset") }.chat(request())

            assertTrue((response as LlmResponse.Failure).error is LlmError.Network)
        }

    @Test
    fun `an invalid response body is reported as malformed`() =
        runTest {
            val response = provider { json("not json") }.chat(request())

            assertTrue((response as LlmResponse.Failure).error is LlmError.MalformedResponse)
        }

    @Test
    fun `chat rethrows cancellation instead of reporting a network error`() =
        runTest {
            val provider = provider { throw CancellationException("cancelled") }

            assertFailsWith<CancellationException> { provider.chat(request()) }
        }

    @Test
    fun `listModels returns the sorted model ids with the default model first`() =
        runTest {
            val provider = provider(defaultModel = "my-model") { json("""{"data":[{"id":"o3"},{"id":"gpt-4o"}]}""") }

            val result = provider.listModels() as ModelDiscoveryResult.Success

            assertEquals(listOf("my-model", "gpt-4o", "o3").map(::ModelInfo), result.models)
            assertEquals("https://api.openai.com/v1/models", captured.single().url.toString())
        }

    @Test
    fun `listModels without a model endpoint falls back to the default model or reports unsupported`() =
        runTest {
            val withDefault = provider(defaultModel = "m1") { json("{}", HttpStatusCode.NotFound) }.listModels()
            val without = provider { json("{}", HttpStatusCode.NotFound) }.listModels()

            assertEquals(ModelDiscoveryResult.Success(listOf(ModelInfo("m1"))), withDefault)
            assertTrue(without is ModelDiscoveryResult.Unsupported)
        }

    @Test
    fun `listModels maps an authentication failure`() =
        runTest {
            val result = provider { json("""{"error":{"message":"bad key"}}""", HttpStatusCode.Unauthorized) }.listModels()

            assertTrue((result as ModelDiscoveryResult.Failure).error is LlmError.Authentication)
        }

    @Test
    fun `testConnection succeeds when the model list loads`() =
        runTest {
            val result = provider { json("""{"data":[]}""") }.testConnection()

            assertTrue(result is ConnectionTestResult.Success)
        }

    @Test
    fun `testConnection pings with a one token chat when the server has no model list`() =
        runTest {
            val provider =
                provider(baseUrl = "http://10.0.2.2:11434/v1", apiKey = null, defaultModel = "llama3") { request ->
                    if (request.url.encodedPath.endsWith("/models")) json("{}", HttpStatusCode.NotFound) else json(textCompletion)
                }

            val result = provider.testConnection()

            assertTrue(result is ConnectionTestResult.Success)
            assertEquals(1, body()["max_tokens"]!!.jsonPrimitive.int)
            assertEquals("llama3", body()["model"]!!.jsonPrimitive.content)
        }

    @Test
    fun `testConnection without a model list needs a default model`() =
        runTest {
            val result = provider { json("{}", HttpStatusCode.NotFound) }.testConnection()

            assertTrue((result as ConnectionTestResult.Failure).error is LlmError.InvalidRequest)
        }

    @Test
    fun `testConnection reports bad credentials`() =
        runTest {
            val result = provider { json("""{"error":{"message":"bad key"}}""", HttpStatusCode.Unauthorized) }.testConnection()

            assertTrue((result as ConnectionTestResult.Failure).error is LlmError.Authentication)
        }

    private val openAiModelList =
        listOf(
            "babbage-002",
            "chatgpt-4o-latest",
            "dall-e-3",
            "davinci-002",
            "gpt-3.5-turbo-instruct",
            "gpt-4o",
            "gpt-4o-mini",
            "gpt-4o-mini-tts",
            "gpt-4o-transcribe",
            "gpt-image-1",
            "gpt-realtime-2.1",
            "gpt-live-1.1",
            "o3",
            "omni-moderation-latest",
            "text-embedding-3-small",
            "tts-1",
            "whisper-1",
            "gpt-4o-search-preview",
        ).joinToString(",", prefix = """{"data":[""", postfix = "]}") { """{"id":"$it"}""" }

    @Test
    fun `OpenAI model discovery offers chat models only so a new thread never defaults to a non chat model`() =
        runTest {
            val provider = provider { json(openAiModelList) }

            val models = (provider.listModels() as ModelDiscoveryResult.Success).models

            assertEquals(listOf("chatgpt-4o-latest", "gpt-4o", "gpt-4o-mini", "o3"), models.map { it.id })
            val default = provider.resolveDefaultModel(models.map { it.toLlmModel(LlmProviderName.OPENAI_COMPATIBLE) })
            assertEquals("chatgpt-4o-latest", default?.modelName)
        }

    @Test
    fun `a custom endpoint lists every model it reports`() =
        runTest {
            val provider = provider(baseUrl = "http://localhost:11434/v1", apiKey = null) { json(openAiModelList) }

            val ids = (provider.listModels() as ModelDiscoveryResult.Success).models.map { it.id }

            assertTrue("whisper-1" in ids && "text-embedding-3-small" in ids)
            assertEquals(18, ids.size)
        }

    @Test
    fun `the configured default model is offered even when its name looks like a non chat model`() =
        runTest {
            val provider = provider(defaultModel = "ft:gpt-4o:my-org::abc") { json(openAiModelList) }

            val ids = (provider.listModels() as ModelDiscoveryResult.Success).models.map { it.id }

            assertEquals("ft:gpt-4o:my-org::abc", ids.first())
        }

    @Test
    fun `chat model detection follows the model family`() {
        val chat = listOf("gpt-4o", "gpt-4.1-mini", "gpt-5", "o1", "o3-mini", "o4-mini", "chatgpt-4o-latest")
        val other =
            listOf(
                "text-embedding-3-large",
                "tts-1-hd",
                "whisper-1",
                "dall-e-2",
                "gpt-image-2.6-flare",
                "gpt-realtime-2.1-mini",
                "gpt-transcribe",
                "gpt-4o-mini-transcribe",
                "omni-moderation-latest",
                "babbage-002",
                "gpt-3.5-turbo-instruct",
            )

        assertTrue(chat.all(OpenAiCapabilityResolver::isChatModelId))
        assertTrue(other.none(OpenAiCapabilityResolver::isChatModelId))
    }

    private fun delta(
        delta: String,
        finish: String? = null,
    ) = """{"choices":[{"index":0,"delta":$delta${finish?.let { ""","finish_reason":"$it"""" }.orEmpty()}}]}"""

    private fun sse(vararg events: String): String = events.joinToString("") { "data: $it\n\n" }

    private fun MockRequestHandleScope.sseResponse(body: String) =
        respond(body, HttpStatusCode.OK, headersOf("Content-Type", "text/event-stream"))

    @Test
    fun `stream assembles tool call fragments by index and reports usage`() =
        runTest {
            val create = tool("com.example.notes.NoteFunctions#createNote")
            val name = aliasOf(create, ToolNamingPolicy.OPENAI_COMPATIBLE)
            val provider =
                provider {
                    sseResponse(
                        sse(
                            delta("""{"role":"assistant","reasoning_content":"hm"}"""),
                            delta("""{"content":"Sure"}"""),
                            delta(
                                """{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"$name","arguments":""}}]}""",
                            ),
                            delta(
                                """{"tool_calls":[{"index":1,"id":"c2","type":"function","function":{"name":"other","arguments":"{}"}}]}""",
                            ),
                            delta("""{"tool_calls":[{"index":0,"function":{"arguments":"{\"title\""}}]}"""),
                            delta("""{"tool_calls":[{"index":0,"function":{"arguments":":\"x\"}"}}]}""", finish = "tool_calls"),
                            """{"choices":[],"usage":{"prompt_tokens":1,"completion_tokens":2,"total_tokens":3}}""",
                            "[DONE]",
                        ),
                    )
                }

            val events = provider.stream(request(tools = listOf(create))).toList()

            assertTrue(events.first() is LlmStreamEvent.ReasoningDelta)
            assertEquals("Sure", events.filterIsInstance<LlmStreamEvent.TextDelta>().single().text)
            assertEquals(4, events.filterIsInstance<LlmStreamEvent.ToolCallDelta>().size)
            val done = (events.last() as LlmStreamEvent.Completed).response
            assertEquals(FinishReason.TOOL_CALLS, done.finishReason)
            assertEquals(3, done.usage?.totalTokens)
            val calls = done.turn.toolCalls
            assertEquals(listOf("c1", "c2"), calls.map { it.callId })
            assertEquals("""{"title":"x"}""", calls[0].rawArguments)
            assertEquals("com.example.notes.NoteFunctions#createNote", calls[0].functionId)
            assertNull(calls[1].functionId)
            val raw = done.turn.origin!!.raw
            assertEquals("hm", raw["reasoning_content"]!!.jsonPrimitive.contentOrNull)
            assertEquals(2, (raw["tool_calls"] as JsonArray).size)
            assertTrue(body()["stream"]!!.jsonPrimitive.content.toBoolean())
            assertTrue(body()["stream_options"]!!.jsonObject["include_usage"]!!.jsonPrimitive.content.toBoolean())
        }

    @Test
    fun `stream does not ask a custom endpoint for usage`() =
        runTest {
            val provider =
                provider(
                    baseUrl = "http://localhost:1234/v1",
                    apiKey = null,
                ) { sseResponse(sse("""{"choices":[{"delta":{"content":"a"}}]}""", "[DONE]")) }

            val events = provider.stream(request(model = "m")).toList()

            assertFalse("stream_options" in body())
            assertEquals("a", ((events.last() as LlmStreamEvent.Completed).response.turn.parts.single() as AssistantPart.Text).text)
        }

    @Test
    fun `stream reports http failures as a failed event`() =
        runTest {
            val provider = provider { json("""{"error":{"message":"slow down"}}""", HttpStatusCode.TooManyRequests) }

            val events = provider.stream(request()).toList()

            val failed = events.single() as LlmStreamEvent.Failed
            assertTrue(failed.error is LlmError.RateLimited)
        }

    @Test
    fun `stream rethrows cancellation`() =
        runTest {
            val provider = provider { throw CancellationException("cancelled") }

            assertFailsWith<CancellationException> { provider.stream(request()).toList() }
        }

    @Test
    fun `stream reports a dropped connection as a failed event`() =
        runTest {
            val events = provider { throw IOException("reset") }.stream(request()).toList()

            assertTrue((events.single() as LlmStreamEvent.Failed).error is LlmError.Network)
        }

    private suspend fun streamEvents(
        vararg events: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = provider { respond(sse(*events), status, headersOf("Content-Type", "text/event-stream")) }.stream(request()).toList()

    private fun List<LlmStreamEvent>.failure(): LlmError = (last() as LlmStreamEvent.Failed).error

    @Test
    fun `a stream that ends without a finish reason or the done marker fails`() =
        runTest {
            val events = streamEvents(delta("""{"content":"par"}"""))

            assertTrue(events.failure() is LlmError.MalformedResponse)
            assertTrue(events.none { it is LlmStreamEvent.Completed })
        }

    @Test
    fun `a stream with a finish reason but no done marker completes`() =
        runTest {
            val events = streamEvents(delta("""{"content":"ok"}""", finish = "stop"))

            val done = (events.last() as LlmStreamEvent.Completed).response
            assertEquals(FinishReason.STOP, done.finishReason)
        }

    @Test
    fun `an error object in the stream fails it`() =
        runTest {
            val events = streamEvents(delta("""{"content":"a"}"""), """{"error":{"message":"overloaded","code":"503"}}""")

            assertTrue(events.failure() is LlmError.Server)
            assertTrue(events.none { it is LlmStreamEvent.Completed })
        }

    @Test
    fun `an event that is not json fails the stream instead of being skipped`() =
        runTest {
            val events = streamEvents(delta("""{"content":"a"}"""), "not json", "[DONE]")

            assertTrue(events.failure() is LlmError.MalformedResponse)
            assertTrue(events.none { it is LlmStreamEvent.Completed })
        }

    @Test
    fun `an empty data line is ignored`() =
        runTest {
            val events = streamEvents(delta("""{"content":"a"}""", finish = "stop"), "", "[DONE]")

            assertTrue(events.last() is LlmStreamEvent.Completed)
        }

    @Test
    fun `events after the done marker are ignored`() =
        runTest {
            val events = streamEvents(delta("""{"content":"a"}""", finish = "stop"), "[DONE]", "not json")

            assertTrue(events.last() is LlmStreamEvent.Completed)
        }

    @Test
    fun `a server that ignores stream and answers with json still yields the completion`() =
        runTest {
            val create = tool("com.example.notes.NoteFunctions#createNote")
            val name = aliasOf(create, ToolNamingPolicy.OPENAI_COMPATIBLE)
            val body =
                completion(
                    """{"role":"assistant","content":null,""" +
                        """"tool_calls":[{"id":"c1","type":"function","function":{"name":"$name","arguments":"{}"}}]}""",
                    finishReason = "tool_calls",
                )

            val events = provider { json(body) }.stream(request(tools = listOf(create))).toList()

            val done = (events.single() as LlmStreamEvent.Completed).response
            assertEquals(listOf("c1"), done.turn.toolCalls.map { it.callId })
        }

    @Test
    fun `an error body answering a stream request fails it`() =
        runTest {
            val events = provider { json("""{"error":{"message":"bad key"}}""") }.stream(request()).toList()

            assertTrue(events.single() is LlmStreamEvent.Failed)
        }

    @Test
    fun `tool call fragments without an index continue the latest call`() =
        runTest {
            val events =
                streamEvents(
                    delta("""{"tool_calls":[{"id":"c1","type":"function","function":{"name":"f","arguments":"{\"a\""}}]}"""),
                    delta("""{"tool_calls":[{"function":{"arguments":":1}"}}]}""", finish = "tool_calls"),
                    "[DONE]",
                )

            val call = (events.last() as LlmStreamEvent.Completed).response.turn.toolCalls.single()
            assertEquals("""{"a":1}""", call.rawArguments)
        }

    @Test
    fun `parallel calls on the same index with their own ids stay separate`() =
        runTest {
            val events =
                streamEvents(
                    delta("""{"tool_calls":[{"index":0,"id":"c1","function":{"name":"f","arguments":"{\"a\":"}}]}"""),
                    delta("""{"tool_calls":[{"index":0,"function":{"arguments":"1}"}}]}"""),
                    delta(
                        """{"tool_calls":[{"index":0,"id":"c2","function":{"name":"g","arguments":"{\"b\":2}"}}]}""",
                        finish = "tool_calls",
                    ),
                    "[DONE]",
                )

            val calls = (events.last() as LlmStreamEvent.Completed).response.turn.toolCalls
            assertEquals(listOf("c1", "c2"), calls.map { it.callId })
            assertEquals(listOf("""{"a":1}""", """{"b":2}"""), calls.map { it.rawArguments })
            assertEquals(2, events.filterIsInstance<LlmStreamEvent.ToolCallDelta>().map { it.index }.distinct().size)
        }

    @Test
    fun `an arguments fragment under another id with no name fails the stream`() =
        runTest {
            val events =
                streamEvents(
                    delta("""{"tool_calls":[{"index":0,"id":"c1","function":{"name":"f","arguments":"{"}}]}"""),
                    delta("""{"tool_calls":[{"index":0,"id":"other","function":{"arguments":"}"}}]}""", finish = "tool_calls"),
                    "[DONE]",
                )

            assertTrue(events.failure() is LlmError.MalformedResponse)
        }

    @Test
    fun `a failure after the first event is not retried`() =
        runTest {
            var attempts = 0
            val provider =
                provider {
                    attempts++
                    respond(
                        sse(delta("""{"content":"a"}""")),
                        HttpStatusCode.OK,
                        headersOf("Content-Type", "text/event-stream"),
                    )
                }

            val events = provider.stream(request()).toList()

            assertEquals(1, attempts)
            assertTrue(events.first() is LlmStreamEvent.TextDelta)
            assertTrue(events.last() is LlmStreamEvent.Failed)
        }

    @Test
    fun `a call without a function name is removed from the stored message and the turn`() =
        runTest {
            val events =
                streamEvents(
                    delta(
                        """{"tool_calls":[{"index":0,"id":"c1","function":{"arguments":"{}"}},""" +
                            """{"index":1,"id":"c2","function":{"name":"f","arguments":"{}"}}]}""",
                        finish = "tool_calls",
                    ),
                    "[DONE]",
                )

            val turn = (events.last() as LlmStreamEvent.Completed).response.turn
            assertEquals(listOf("c2"), turn.toolCalls.map { it.callId })
            assertEquals(1, (turn.origin!!.raw["tool_calls"] as JsonArray).size)
        }

    @Test
    fun `a message whose calls all lack names keeps no tool calls`() =
        runTest {
            val response =
                provider {
                    val message = """{"role":"assistant","content":"hi","tool_calls":[{"id":"c1","function":{"arguments":"{}"}}]}"""
                    json(completion(message, finishReason = "tool_calls"))
                }.chat(request())

            val turn = (response as LlmResponse.Success).turn
            assertTrue(turn.toolCalls.isEmpty())
            assertFalse("tool_calls" in turn.origin!!.raw)
        }

    private companion object {
        const val OPENAI_URL = "https://api.openai.com/v1"
    }
}
