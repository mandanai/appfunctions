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
package com.example.appfunctions.agent.llm.gemini

import android.util.Log
import androidx.appfunctions.AppFunctionName
import androidx.appfunctions.metadata.AppFunctionComponentsMetadata
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionPackageMetadata
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.ServiceTier
import com.example.appfunctions.agent.domain.tools.ToolSet
import com.example.appfunctions.agent.domain.tools.aliasOf
import com.example.appfunctions.agent.domain.tools.toolSetOf
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderTimeouts
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.configuration.ToolCallingMode
import com.example.appfunctions.agent.llm.configuration.ToolCallingSettings
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConnectionTestResult
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.ConversationItem.AssistantTurn
import com.example.appfunctions.agent.llm.core.ConversationItem.UserMessage
import com.example.appfunctions.agent.llm.core.FinishReason
import com.example.appfunctions.agent.llm.core.GenerationOptions
import com.example.appfunctions.agent.llm.core.GenerationParameter
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.LlmRequest
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.core.LlmStreamEvent
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.llm.core.ProviderOrigin
import com.example.appfunctions.agent.llm.core.Support
import com.example.appfunctions.agent.llm.core.TokenUsage
import com.example.appfunctions.agent.llm.core.ToolResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class GeminiChatProviderTest {
    private val captured = mutableListOf<HttpRequestData>()

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
    }

    private fun engine(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): GeminiProviderImpl =
        GeminiProviderImpl(
            HttpClient(
                MockEngine { request ->
                    captured += request
                    handler(request)
                },
            ) {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            },
            GeminiToolRenderer(),
        )

    private fun MockRequestHandleScope.json(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = respond(body, status, headersOf("Content-Type", "application/json"))

    private val okResponse = """{"id":"interaction_new","steps":[{"type":"model_output","content":[{"type":"text","text":"Hello"}]}]}"""

    private fun provider(
        profile: ProviderProfile = ProviderProfile.defaultGemini(),
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { json(okResponse) },
    ) = GeminiChatProvider(ProviderConfiguration.Gemini(profile, Secret("key")), engine(handler))

    private fun gemini(
        interactionId: String,
        vararg parts: AssistantPart,
    ) = AssistantTurn(
        parts.toList(),
        ProviderOrigin(
            LlmProviderName.GEMINI,
            "gemini-3-flash",
            buildJsonObject { put(GEMINI_INTERACTION_ID_KEY, JsonPrimitive(interactionId)) },
        ),
    )

    private fun openAi() =
        AssistantTurn(
            listOf(AssistantPart.Text("from openai")),
            ProviderOrigin(LlmProviderName.OPENAI_COMPATIBLE, "gpt", buildJsonObject {}),
        )

    private fun request(
        conversation: List<ConversationItem>,
        options: GenerationOptions = GenerationOptions(),
        tools: List<AppFunctionMetadata> = emptyList(),
        model: String = "gemini-3-flash",
    ) = LlmRequest(model, "system prompt", conversation, toolSetOf(tools), options)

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

    private fun geminiFrom(
        profileId: String?,
        interactionId: String,
    ) = AssistantTurn(
        listOf(AssistantPart.Text("answer")),
        ProviderOrigin(
            LlmProviderName.GEMINI,
            "gemini-3-flash",
            buildJsonObject { put(GEMINI_INTERACTION_ID_KEY, JsonPrimitive(interactionId)) },
            profileId,
        ),
    )

    @Test
    fun `a produced assistant turn records the profile that produced it`() =
        runTest {
            val response = provider().chat(request(listOf(UserMessage("hi")))) as LlmResponse.Success

            assertEquals(ProviderProfile.DEFAULT_GEMINI_ID, response.turn.origin?.profileId)
        }

    @Test
    fun `token usage in the response is passed on, whatever the field is called`() =
        runTest {
            val spellings =
                listOf(
                    """{"total_input_tokens":11,"total_output_tokens":4,"total_tokens":15}""",
                    """{"prompt_token_count":11,"candidates_token_count":4,"total_token_count":15}""",
                    """{"promptTokenCount":11,"candidatesTokenCount":4,"totalTokenCount":15}""",
                )
            spellings.forEach { usage ->
                val body = """{"id":"i1","usage":$usage,"steps":[{"type":"model_output","content":[{"type":"text","text":"Hi"}]}]}"""

                val response = provider { json(body) }.chat(request(listOf(ConversationItem.UserMessage("hi"))))

                assertEquals(TokenUsage(11, 4, 15), (response as LlmResponse.Success).usage)
            }
        }

    @Test
    fun `a response without usage reports none rather than zeros`() =
        runTest {
            val response = provider().chat(request(listOf(ConversationItem.UserMessage("hi"))))

            assertEquals(null, (response as LlmResponse.Success).usage)
        }

    @Test
    fun `partial usage keeps only what was reported`() =
        runTest {
            val body =
                """{"id":"i1","usage":{"total_tokens":9},"steps":[{"type":"model_output","content":[{"type":"text","text":"Hi"}]}]}"""

            val response = provider { json(body) }.chat(request(listOf(ConversationItem.UserMessage("hi"))))

            assertEquals(TokenUsage(null, null, 9), (response as LlmResponse.Success).usage)
        }

    @Test
    fun `an interaction of the same profile anchors the next message`() =
        runTest {
            provider().chat(request(listOf(UserMessage("old"), geminiFrom(ProviderProfile.DEFAULT_GEMINI_ID, "i1"), UserMessage("new"))))

            assertEquals("i1", body()["previous_interaction_id"]!!.jsonPrimitive.content)
            assertEquals("new", body()["input"]!!.jsonPrimitive.content)
        }

    @Test
    fun `an interaction of another Gemini profile never anchors, since its key may be another account`() =
        runTest {
            provider().chat(request(listOf(UserMessage("old"), geminiFrom("work-gemini", "i-work"), UserMessage("new"))))

            val body = body()
            assertFalse("previous_interaction_id" in body)
            val input = body["input"]!!.jsonPrimitive.content
            assertTrue(input.contains("old"))
            assertTrue(input.contains("answer"))
            assertTrue(input.contains("new"))
        }

    @Test
    fun `profile timeouts reach the request`() =
        runTest {
            val profile = ProviderProfile.defaultGemini().copy(timeouts = ProviderTimeouts(1_000, 2_000, 3_000))

            provider(profile).chat(request(listOf(UserMessage("hi"))))

            val config = captured.single().getCapabilityOrNull(HttpTimeoutCapability)
            assertEquals(1_000L, config?.connectTimeoutMillis)
            assertEquals(2_000L, config?.socketTimeoutMillis)
            assertEquals(3_000L, config?.requestTimeoutMillis)
        }

    @Test
    fun `turning tool calling off sends no tools and reports it unsupported`() =
        runTest {
            val profile = ProviderProfile.defaultGemini().copy(toolCalling = ToolCallingSettings(ToolCallingMode.DISABLED))
            val provider = provider(profile)

            provider.chat(request(listOf(UserMessage("hi")), tools = listOf(tool("create"))))

            assertFalse("tools" in body())
            assertFalse(provider.capabilitiesFor("gemini-3-flash").toolCalling is Support.Supported)
        }

    @Test
    fun `a profile model becomes the default and the context window is surfaced`() {
        val profile = ProviderProfile.defaultGemini().copy(modelId = "gemini-pro-latest", contextWindowHint = 1_000_000)
        val provider = provider(profile)

        assertEquals("gemini-pro-latest", provider.defaultModelName)
        assertEquals(1_000_000, provider.capabilitiesFor("gemini-3-flash").contextWindowTokens)
    }

    @Test
    fun `a new message continues the last Gemini interaction and sends only that message`() =
        runTest {
            provider().chat(request(listOf(UserMessage("old"), gemini("i1", AssistantPart.Text("answer")), UserMessage("new"))))

            val body = body()
            assertEquals("i1", body["previous_interaction_id"]!!.jsonPrimitive.content)
            assertEquals("new", body["input"]!!.jsonPrimitive.content)
            assertEquals("system prompt", body["system_instruction"]!!.jsonPrimitive.content)
            assertEquals("gemini-3-flash", body["model"]!!.jsonPrimitive.content)
        }

    @Test
    fun `the request body is identical to the one the engine always sent`() =
        runTest {
            val direct = engine { json(okResponse) }
            direct.generateResponse(
                previousInteractionId = "i1",
                input = GeminiInput.UserMessage("new"),
                toolSet = ToolSet.NONE,
                apiKey = "key",
                modelName = "gemini-3-flash",
                systemInstruction = "system prompt",
            )
            provider().chat(request(listOf(UserMessage("old"), gemini("i1"), UserMessage("new"))))

            assertEquals((captured[0].body as TextContent).text, (captured[1].body as TextContent).text)
        }

    @Test
    fun `tool results answer the calls of the last Gemini interaction`() =
        runTest {
            val create = tool("com.example.notes.NoteFunctions#createNote")
            val call = AssistantPart.ToolCall("c1", aliasOf(create), "{}", "com.example.notes", create.id)
            val results = ConversationItem.ToolResults(listOf(ToolResult("c1", call.wireName, create.id, "done")))

            provider().chat(request(listOf(UserMessage("hi"), gemini("i1", call), results), tools = listOf(create)))

            val body = body()
            assertEquals("i1", body["previous_interaction_id"]!!.jsonPrimitive.content)
            val input = body["input"]!!.jsonArray.single().jsonObject
            assertEquals("function_result", input["type"]!!.jsonPrimitive.content)
            assertEquals(call.wireName, input["name"]!!.jsonPrimitive.content)
            assertEquals("c1", input["call_id"]!!.jsonPrimitive.content)
            assertEquals("done", input["result"]!!.jsonPrimitive.content)
        }

    @Test
    fun `the first message starts a new interaction`() =
        runTest {
            provider().chat(request(listOf(UserMessage("hi"))))

            assertFalse("previous_interaction_id" in body())
            assertEquals("hi", body()["input"]!!.jsonPrimitive.content)
        }

    @Test
    fun `a new message after a turn whose calls were never answered to the server starts a new interaction with the history as text`() =
        runTest {
            val dangling = AssistantPart.ToolCall("lost", "t", "{}", "p", "f")
            val interrupted = ConversationItem.ToolResults(listOf(ToolResult("lost", "t", "f", "interrupted")))

            provider().chat(request(listOf(UserMessage("hi"), gemini("i1", dangling), interrupted, UserMessage("never mind"))))

            val body = body()
            assertFalse("previous_interaction_id" in body)
            val input = body["input"]!!.jsonPrimitive.content
            assertTrue(input.contains("Tool t returned: interrupted"))
            assertTrue(input.endsWith("New message:\nnever mind"))
        }

    @Test
    fun `history that Gemini has not seen is sent as text in a new interaction`() =
        runTest {
            provider().chat(
                request(listOf(UserMessage("q1"), gemini("i1", AssistantPart.Text("a1")), UserMessage("q2"), openAi(), UserMessage("q3"))),
            )

            val body = body()
            assertFalse("previous_interaction_id" in body)
            val input = body["input"]!!.jsonPrimitive.content
            assertTrue(input.contains("User: q1"))
            assertTrue(input.contains("Assistant: a1"))
            assertTrue(input.contains("Assistant: from openai"))
            assertTrue(input.endsWith("New message:\nq3"))
        }

    @Test
    fun `history sent as text is cut to the context limit and says so`() =
        runTest {
            val conversation =
                listOf(
                    UserMessage("old question ".repeat(20)),
                    openAi(),
                    UserMessage("middle question"),
                    gemini("i1", AssistantPart.Text("middle answer")),
                    UserMessage("q3"),
                    openAi(),
                    UserMessage("latest"),
                )

            provider().chat(request(conversation).copy(maxContextChars = 100))

            val input = body()["input"]!!.jsonPrimitive.content
            assertFalse(input.contains("old question"))
            assertTrue(input.contains("left out to fit the context limit"))
            assertTrue(input.endsWith("New message:\nlatest"))
        }

    @Test
    fun `history sent as text that cannot fit even without earlier turns is a request error`() =
        runTest {
            val conversation = listOf(UserMessage("q1"), openAi(), UserMessage("x".repeat(2_000)))

            val response = provider().chat(request(conversation).copy(maxContextChars = 100))

            assertTrue((response as LlmResponse.Failure).error is LlmError.InvalidRequest)
            assertTrue(captured.isEmpty())
        }

    @Test
    fun `a conversation that ends with an assistant turn is rejected`() =
        runTest {
            val response = provider().chat(request(listOf(UserMessage("hi"), gemini("i1"))))

            assertTrue((response as LlmResponse.Failure).error is LlmError.InvalidRequest)
            assertTrue(captured.isEmpty())
        }

    @Test
    fun `service tier is sent only when requested and other options are dropped with a warning`() =
        runTest {
            val response =
                provider().chat(
                    request(
                        listOf(UserMessage("hi")),
                        GenerationOptions(serviceTier = ServiceTier.PRIORITY, temperature = 0.1, maxOutputTokens = 10),
                    ),
                )

            assertEquals("priority", body()["service_tier"]!!.jsonPrimitive.content)
            assertFalse("temperature" in body())
            assertEquals(
                setOf(GenerationParameter.TEMPERATURE, GenerationParameter.MAX_OUTPUT_TOKENS),
                (response as LlmResponse.Success).warnings.map { it.parameter }.toSet(),
            )
        }

    @Test
    fun `a response becomes a neutral turn anchored on its interaction`() =
        runTest {
            val create = tool("com.example.notes.NoteFunctions#createNote")
            val name = aliasOf(create)
            val response =
                provider {
                    json(
                        """{"id":"i9","steps":[
                            {"type":"model_output","content":[{"type":"text","text":"On it"}]},
                            {"type":"function_call","id":"c1","name":"$name","arguments":{"title":"x"}},
                            {"type":"function_call","id":"c2","name":"ghost","arguments":{}}]}""",
                    )
                }.chat(request(listOf(UserMessage("hi")), tools = listOf(create))) as LlmResponse.Success

            assertEquals(FinishReason.TOOL_CALLS, response.finishReason)
            val parts = response.turn.parts
            assertEquals(AssistantPart.Text("On it"), parts[0])
            val resolved = parts[1] as AssistantPart.ToolCall
            assertEquals(name, resolved.wireName)
            assertEquals(create.id, resolved.functionId)
            assertEquals("""{"title":"x"}""", resolved.rawArguments)
            assertNull((parts[2] as AssistantPart.ToolCall).functionId)
            assertEquals("i9", response.turn.origin!!.raw[GEMINI_INTERACTION_ID_KEY]!!.jsonPrimitive.content)
            assertEquals(LlmProviderName.GEMINI, response.turn.origin!!.providerType)
        }

    @Test
    fun `a malformed success body is a malformed-response failure, not an exception`() =
        runTest {
            suspend fun errorFor(body: String) =
                (provider { json(body) }.chat(request(listOf(UserMessage("hi")))) as LlmResponse.Failure).error

            assertTrue(errorFor("not json at all") is LlmError.MalformedResponse)
            assertTrue(errorFor("""["a"]""") is LlmError.MalformedResponse)
            assertTrue(errorFor("""{"id":{"nested":1},"steps":[]}""") is LlmError.MalformedResponse)
            assertTrue(errorFor("""{"id":"i1","steps":["oops"]}""") is LlmError.MalformedResponse)
        }

    @Test
    fun `a call with non-object arguments is kept so it can be answered`() =
        runTest {
            val create = tool("com.example.notes.NoteFunctions#createNote")
            val name = aliasOf(create)
            val response =
                provider {
                    json("""{"id":"i2","steps":[{"type":"function_call","id":"c7","name":"$name","arguments":"oops"}]}""")
                }.chat(request(listOf(UserMessage("hi")), tools = listOf(create))) as LlmResponse.Success

            val call = response.turn.parts.single() as AssistantPart.ToolCall
            assertEquals("c7", call.callId)
            assertEquals(name, call.wireName)
            assertNull(call.functionId)
            assertEquals(FinishReason.TOOL_CALLS, response.finishReason)
        }

    @Test
    fun `http failures map to typed errors`() =
        runTest {
            suspend fun errorFor(status: HttpStatusCode) =
                (provider { json("{}", status) }.chat(request(listOf(UserMessage("hi")))) as LlmResponse.Failure).error

            assertTrue(errorFor(HttpStatusCode.Forbidden) is LlmError.Authentication)
            assertTrue(errorFor(HttpStatusCode.TooManyRequests) is LlmError.RateLimited)
            assertTrue(errorFor(HttpStatusCode.BadGateway) is LlmError.Server)
            assertTrue(errorFor(HttpStatusCode.BadRequest) is LlmError.InvalidRequest)
        }

    @Test
    fun `a dropped connection is a network error`() =
        runTest {
            val response = provider { throw java.io.IOException("reset") }.chat(request(listOf(UserMessage("hi"))))

            assertTrue((response as LlmResponse.Failure).error is LlmError.Network)
        }

    @Test
    fun `cancellation is rethrown by chat and by model discovery`() =
        runTest {
            val cancelling = provider { throw CancellationException("cancelled") }

            assertCancelled { cancelling.chat(request(listOf(UserMessage("hi")))) }
            assertCancelled { cancelling.listModels() }
            assertCancelled { cancelling.testConnection() }
        }

    private suspend fun assertCancelled(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected CancellationException")
        } catch (e: CancellationException) {
            // expected
        }
    }

    @Test
    fun `streaming is declared unsupported and stream fails explicitly`() =
        runTest {
            val provider = provider()

            assertTrue(provider.capabilitiesFor("gemini-3-flash").streaming is Support.Unsupported)
            val events = provider.stream(request(listOf(UserMessage("hi")))).toList()
            assertEquals(LlmError.Unsupported("streaming"), (events.single() as LlmStreamEvent.Failed).error)
            assertTrue(captured.isEmpty())
        }

    @Test
    fun `capabilities say what Gemini takes`() {
        val provider = provider()
        val modern = provider.capabilitiesFor("gemini-3-flash")
        val legacy = provider.capabilitiesFor("gemini-2.5-flash")

        assertTrue(modern.supports(GenerationParameter.SERVICE_TIER))
        assertFalse(modern.supports(GenerationParameter.TEMPERATURE))
        assertTrue(modern.imagesInToolResults is Support.Supported)
        assertTrue(legacy.imagesInToolResults is Support.Unsupported)
        assertTrue(modern.reasoningEffort is Support.Unsupported)
        assertTrue(modern.strictToolSchemas is Support.Unsupported)
    }

    @Test
    fun `the size of a declaration is what the engine renders for it`() {
        val create = tool("create")
        val declaration = toolSetOf(listOf(create)).registry.declarations.single()

        assertEquals(GeminiToolRenderer().render(declaration).toString().length, provider().toolDeclarationSize(declaration))
    }

    @Test
    fun `listModels and testConnection use the model list`() =
        runTest {
            val provider =
                provider { json("""{"models":[{"name":"models/gemini-3-flash","supportedGenerationMethods":["generateContent"]}]}""") }

            assertEquals(listOf("gemini-3-flash"), (provider.listModels() as ModelDiscoveryResult.Success).models.map { it.id })
            assertTrue(provider.testConnection() is ConnectionTestResult.Success)
        }

    @Test
    fun `a rejected key fails the connection test`() =
        runTest {
            val result = provider { json("{}", HttpStatusCode.Forbidden) }.testConnection()

            assertTrue((result as ConnectionTestResult.Failure).error is LlmError.Authentication)
        }

    @Test
    fun `default model name comes from the engine`() {
        assertEquals("gemini-flash-latest", provider().defaultModelName)
    }
}
