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
package com.example.appfunctions.agent.data

import androidx.appfunctions.metadata.AppFunctionComponentsMetadata
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionParameterMetadata
import androidx.appfunctions.metadata.AppFunctionParcelableTypeMetadata
import androidx.appfunctions.metadata.AppFunctionResponseMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import androidx.test.platform.app.InstrumentationRegistry
import com.example.appfunctions.agent.domain.tools.AppFunctionSchemaMapper
import com.example.appfunctions.agent.domain.tools.BuildToolSetUseCase
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.core.LlmRequest
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.llm.core.ToolResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Base class for integration tests for [LlmProvider] implementations.
 *
 * Subclasses must provide the specific provider instance and model name.
 */
abstract class LlmProviderIntegrationTestBase {
    protected lateinit var provider: LlmProvider
    protected lateinit var apiKey: String
    private lateinit var httpClient: HttpClient

    /** The name of the model to use for testing. */
    protected abstract val modelName: String

    /** Creates the specific [LlmProvider] instance, bound to [apiKey]. */
    protected abstract fun createProvider(
        httpClient: HttpClient,
        apiKey: String,
    ): LlmProvider

    /** Returns the argument key used to retrieve the API key from instrumentation arguments. */
    protected abstract val apiKeyArgumentKey: String

    @Before
    fun setUp() {
        val arguments = InstrumentationRegistry.getArguments()
        apiKey = arguments.getString(apiKeyArgumentKey) ?: ""
        assumeTrue(
            "API key is required. Please provide it via instrumentation arguments.",
            apiKey.isNotEmpty() && apiKey != "PLACEHOLDER",
        )

        httpClient =
            HttpClient(OkHttp) {
                install(ContentNegotiation) {
                    json(
                        Json {
                            ignoreUnknownKeys = true
                            isLenient = true
                        },
                    )
                }
            }
        provider = createProvider(httpClient, apiKey)
    }

    private suspend fun chat(
        conversation: List<ConversationItem>,
        tools: List<AppFunctionMetadata> = emptyList(),
        provider: LlmProvider = this.provider,
    ): LlmResponse =
        provider.chat(
            LlmRequest(
                model = modelName,
                systemInstruction = "You are a helpful assistant.",
                conversation = conversation,
                toolSet = BuildToolSetUseCase(AppFunctionSchemaMapper()).build(tools, provider.capabilitiesFor(modelName).toolNaming),
            ),
        )

    private fun LlmResponse.success(): LlmResponse.Success {
        assertTrue("Expected Success but got $this", this is LlmResponse.Success)
        return this as LlmResponse.Success
    }

    private fun LlmResponse.Success.text(): String? = turn.parts.filterIsInstance<AssistantPart.Text>().firstOrNull()?.text

    private fun stringTool(
        id: String,
        packageName: String,
        parameterName: String,
        parameterDescription: String,
        description: String,
        response: AppFunctionResponseMetadata =
            AppFunctionResponseMetadata(
                valueType = AppFunctionStringTypeMetadata(isNullable = false),
                description = "Returns a string",
            ),
    ): AppFunctionMetadata =
        AppFunctionMetadata(
            id = id,
            packageName = packageName,
            isEnabled = true,
            schema = null,
            parameters =
                listOf(
                    AppFunctionParameterMetadata(
                        name = parameterName,
                        isRequired = true,
                        dataType = AppFunctionStringTypeMetadata(isNullable = false),
                        description = parameterDescription,
                    ),
                ),
            response = response,
            components = AppFunctionComponentsMetadata(emptyMap()),
            description = description,
            deprecation = null,
        )

    private fun weatherTool() =
        stringTool(
            id = "com.example.appfunctions.agent.get_weather",
            packageName = "com.example.appfunctions.agent",
            parameterName = "location",
            parameterDescription = "The location to get weather for",
            description = "Gets the weather for a given location.",
        )

    @Test
    fun chat_realTest() =
        runBlocking {
            val response = chat(listOf(ConversationItem.UserMessage("Tell me a short joke about programming."))).success()

            val text = response.text()
            println("Real Test Response: $text")
            assertNotNull(text)
            assertTrue(text!!.isNotEmpty())
        }

    @Test
    fun chat_conversationIsRememberedTest() =
        runBlocking {
            val first = chat(listOf(ConversationItem.UserMessage("My name is Phil."))).success()

            val second =
                chat(
                    listOf(
                        ConversationItem.UserMessage("My name is Phil."),
                        first.turn,
                        ConversationItem.UserMessage("What is my name?"),
                    ),
                ).success()

            val text = second.text()
            println("Conversation Test Response 2: $text")
            assertNotNull(text)
            assertTrue(text!!.contains("Phil"))
        }

    @Test
    fun chat_toolCallTest() =
        runBlocking {
            val response =
                chat(listOf(ConversationItem.UserMessage("Tell me the weather in Mountain View")), listOf(weatherTool())).success()

            val toolCalls = response.turn.toolCalls
            println("Tool Calls: $toolCalls")

            assertTrue(toolCalls.isNotEmpty())
            assertEquals("com.example.appfunctions.agent", toolCalls[0].packageName)
            assertEquals("com.example.appfunctions.agent.get_weather", toolCalls[0].functionId)
        }

    @Test
    fun chat_toolCallWithLongNameTest() =
        runBlocking {
            val longPackageName = "com.example.verylongpackagename.that.exceeds.sixtyfour.chars"
            val tool =
                stringTool(
                    id = "my_function",
                    packageName = longPackageName,
                    parameterName = "param1",
                    parameterDescription = "A parameter",
                    description = "Greets the user with a message.",
                )

            val response = chat(listOf(ConversationItem.UserMessage("Greet me with 'hello'")), listOf(tool)).success()

            val toolCalls = response.turn.toolCalls
            println("Long Tool Calls: $toolCalls")
            assertTrue(toolCalls.isNotEmpty())
            assertEquals(longPackageName, toolCalls[0].packageName)
            assertEquals("my_function", toolCalls[0].functionId)
            assertEquals("hello", Json.parseToJsonElement(toolCalls[0].rawArguments).jsonObject["param1"]!!.jsonPrimitive.content)
        }

    @Test
    fun chat_toolCallWithPendingIntentResponseTest() =
        runBlocking {
            val tool =
                stringTool(
                    id = "com.example.appfunctions.agent.open_email",
                    packageName = "com.example.appfunctions.agent",
                    parameterName = "recipient",
                    parameterDescription = "The recipient of the email",
                    description = "Opens the email app with a dynamic recipient.",
                    response =
                        AppFunctionResponseMetadata(
                            valueType = AppFunctionParcelableTypeMetadata(qualifiedName = "android.app.PendingIntent", isNullable = false),
                            description = "Returns a PendingIntent",
                        ),
                )

            val response = chat(listOf(ConversationItem.UserMessage("Open email for Phil")), listOf(tool)).success()

            val toolCalls = response.turn.toolCalls
            assertTrue(toolCalls.isNotEmpty())
            assertEquals("com.example.appfunctions.agent", toolCalls[0].packageName)
            assertEquals("com.example.appfunctions.agent.open_email", toolCalls[0].functionId)
            assertEquals("Phil", Json.parseToJsonElement(toolCalls[0].rawArguments).jsonObject["recipient"]!!.jsonPrimitive.content)
        }

    @Test
    fun chat_invalidApiKeyTest() =
        runBlocking {
            val invalid = createProvider(httpClient, "INVALID_KEY")

            val response = chat(listOf(ConversationItem.UserMessage("Hello")), provider = invalid)

            assertTrue("Expected Failure but got $response", response is LlmResponse.Failure)
            assertTrue((response as LlmResponse.Failure).error.message.isNotBlank())
        }

    @Test
    fun chat_toolResponseTest() =
        runBlocking {
            val user = ConversationItem.UserMessage("Tell me the weather in Mountain View")
            val first = chat(listOf(user), listOf(weatherTool())).success()
            val call = first.turn.toolCalls.first()
            assertNotNull(call.callId)

            val results =
                ConversationItem.ToolResults(
                    listOf(ToolResult(call.callId, call.wireName, call.functionId!!, "It is sunny in Mountain View")),
                )
            val second = chat(listOf(user, first.turn, results), listOf(weatherTool())).success()

            val text = second.text()
            println("Tool Response Test Response: $text")
            assertNotNull(text)
            assertTrue(text!!.contains("sunny"))
        }

    @Test
    fun listModels_realTest() =
        runBlocking {
            val result = provider.listModels()

            println("Available Models: $result")
            assertTrue(result is ModelDiscoveryResult.Success)
            assertTrue((result as ModelDiscoveryResult.Success).models.any { it.id == modelName })
        }

    @Test
    fun listModels_invalidApiKeyTest() =
        runBlocking {
            val result = createProvider(httpClient, "INVALID_KEY").listModels()

            assertTrue("Expected Failure but got $result", result is ModelDiscoveryResult.Failure)
        }
}
