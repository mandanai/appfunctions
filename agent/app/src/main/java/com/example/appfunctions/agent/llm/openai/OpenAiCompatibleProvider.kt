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
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.appfunction.selectDistinctTools
import com.example.appfunctions.agent.llm.configuration.AuthHeader
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderProfileValidator
import com.example.appfunctions.agent.llm.configuration.ToolCallingMode
import com.example.appfunctions.agent.llm.core.ConnectionTestResult
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.DroppedParameter
import com.example.appfunctions.agent.llm.core.GenerationOptions
import com.example.appfunctions.agent.llm.core.GenerationParameter
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.core.LlmRequest
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.core.LlmStreamEvent
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.llm.core.ModelInfo
import com.example.appfunctions.agent.llm.core.OutputLimit
import com.example.appfunctions.agent.llm.core.ProviderCapabilities
import com.example.appfunctions.agent.llm.core.Support
import com.example.appfunctions.agent.llm.mapping.TranscriptSanitizer
import com.example.appfunctions.agent.llm.mapping.llmErrorForStatus
import com.example.appfunctions.agent.llm.mapping.restrictTo
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.TimeSource

/**
 * A Chat Completions server (OpenAI or compatible) behind the provider-neutral contract. The server
 * keeps no conversation, so every request carries the whole transcript.
 */
class OpenAiCompatibleProvider(
    private val configuration: ProviderConfiguration.OpenAiCompatible,
    private val httpClient: HttpClient,
    private val toolConverter: OpenAiToolConverter,
) : LlmProvider {
    override val providerType: LlmProviderName = LlmProviderName.OPENAI_COMPATIBLE

    private val profile = configuration.profile

    override val defaultModelName: String? = profile.modelId

    private val isOpenAiHost = hostOf(configuration.baseUrl) == ProviderProfile.OPENAI_HOST

    private val capabilityResolver =
        OpenAiCapabilityResolver(
            isOpenAiHost = isOpenAiHost,
            tokenLimitWireName = profile.tokenLimitParameter.wireName,
            toolCallingEnabled = profile.toolCalling.mode == ToolCallingMode.AUTO,
            contextWindowTokens = profile.contextWindowHint,
        )

    override fun capabilitiesFor(model: String): ProviderCapabilities = capabilityResolver.resolve(model)

    private class BuiltRequest(
        val body: String,
        val tools: List<androidx.appfunctions.metadata.AppFunctionMetadata>,
        val dropped: List<DroppedParameter>,
    )

    override suspend fun chat(request: LlmRequest): LlmResponse {
        val built = buildRequest(request, stream = false)
        val response =
            try {
                httpClient.post(url("chat/completions")) { applyCommon(built.body, profile.timeouts.requestMillis) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return LlmResponse.Failure(LlmError.Network("Network error: ${e.message}", e))
            }
        val text = response.bodyAsText()
        Log.d(TAG, "Chat completion ${response.status} (${text.length} chars)")
        if (response.status.value !in 200..299) return LlmResponse.Failure(response.toError(text))
        val body =
            try {
                JSON.parseToJsonElement(text).jsonObject
            } catch (e: SerializationException) {
                return LlmResponse.Failure(LlmError.MalformedResponse("The response is not valid JSON"))
            } catch (e: IllegalArgumentException) {
                return LlmResponse.Failure(LlmError.MalformedResponse("The response is not a JSON object"))
            }
        return parseChatCompletion(body, request.model, profile.id, built.tools, toolConverter, built.dropped)
    }

    override fun stream(request: LlmRequest): Flow<LlmStreamEvent> =
        flow {
            val built = buildRequest(request, stream = true)
            httpClient.prepareRequest(url("chat/completions")) {
                method = HttpMethod.Post
                applyCommon(built.body, profile.timeouts.requestMillis * STREAM_REQUEST_TIMEOUT_FACTOR)
            }.execute { response ->
                if (response.status.value !in 200..299) {
                    emit(LlmStreamEvent.Failed(response.toError(response.bodyAsText())))
                    return@execute
                }
                val accumulator = StreamAccumulator()
                var done = false
                response.bodyAsChannel().lines().sseEvents().collect { data ->
                    if (done) return@collect
                    if (data.trim() == DONE_SENTINEL) {
                        done = true
                        return@collect
                    }
                    val chunk = parseChunk(data) ?: return@collect
                    accumulator.accept(chunk).forEach { emit(it) }
                }
                emit(
                    LlmStreamEvent.Completed(
                        LlmResponse.Success(
                            turn =
                                parseAssistantMessage(
                                    accumulator.assembledMessage(),
                                    request.model,
                                    profile.id,
                                    built.tools,
                                    toolConverter,
                                ),
                            finishReason = accumulator.finishReason.toFinishReason(),
                            usage = accumulator.usage,
                            warnings = built.dropped,
                        ),
                    ),
                )
            }
        }.catch { e ->
            if (e is CancellationException) throw e
            emit(LlmStreamEvent.Failed(LlmError.Network("Network error: ${e.message}", e)))
        }

    override suspend fun testConnection(): ConnectionTestResult {
        val start = TimeSource.Monotonic.markNow()
        return when (val models = fetchModels()) {
            is ModelsFetch.Failure -> ConnectionTestResult.Failure(models.error)
            is ModelsFetch.Listed -> ConnectionTestResult.Success(start.elapsedNow().inWholeMilliseconds)
            ModelsFetch.NotAvailable -> pingWithChat(start)
        }
    }

    private suspend fun pingWithChat(start: TimeSource.Monotonic.ValueTimeMark): ConnectionTestResult {
        val model =
            profile.modelId
                ?: return ConnectionTestResult.Failure(
                    LlmError.InvalidRequest("This server has no model list; set a default model to test the connection"),
                )
        val response =
            chat(
                LlmRequest(
                    model = model,
                    systemInstruction = "",
                    conversation = listOf(ConversationItem.UserMessage("ping")),
                    options = GenerationOptions(maxOutputTokens = 1),
                ),
            )
        return when (response) {
            is LlmResponse.Failure -> ConnectionTestResult.Failure(response.error)
            is LlmResponse.Success -> ConnectionTestResult.Success(start.elapsedNow().inWholeMilliseconds)
        }
    }

    override suspend fun listModels(): ModelDiscoveryResult =
        when (val models = fetchModels()) {
            is ModelsFetch.Failure -> ModelDiscoveryResult.Failure(models.error)
            is ModelsFetch.Listed ->
                ModelDiscoveryResult.Success(
                    (listOfNotNull(profile.modelId) + models.ids.filter(::isOfferedModel)).distinct().map(::ModelInfo),
                )
            ModelsFetch.NotAvailable ->
                profile.modelId?.let { ModelDiscoveryResult.Success(listOf(ModelInfo(it))) }
                    ?: ModelDiscoveryResult.Unsupported("The server does not list its models")
        }

    /** OpenAI's own list also holds embedding, speech, image and moderation models; other servers are taken at their word. */
    private fun isOfferedModel(id: String): Boolean = !isOpenAiHost || OpenAiCapabilityResolver.isChatModelId(id)

    private sealed interface ModelsFetch {
        data class Listed(val ids: List<String>) : ModelsFetch

        data object NotAvailable : ModelsFetch

        data class Failure(val error: LlmError) : ModelsFetch
    }

    private suspend fun fetchModels(): ModelsFetch {
        val response =
            try {
                httpClient.get(url("models")) {
                    applyHeaders()
                    timeout {
                        connectTimeoutMillis = profile.timeouts.connectMillis
                        socketTimeoutMillis = profile.timeouts.readMillis
                        requestTimeoutMillis = minOf(DISCOVERY_TIMEOUT_MS, profile.timeouts.requestMillis)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ModelsFetch.Failure(LlmError.Network("Network error: ${e.message}", e))
            }
        val text = response.bodyAsText()
        if (response.status.value == HTTP_NOT_FOUND || response.status.value == HTTP_METHOD_NOT_ALLOWED) return ModelsFetch.NotAvailable
        if (response.status.value !in 200..299) return ModelsFetch.Failure(response.toError(text))
        return try {
            val data = JSON.parseToJsonElement(text).jsonObject["data"] as? JsonArray
            ModelsFetch.Listed(
                data.orEmpty().mapNotNull { (it as? JsonObject)?.get("id")?.let { id -> (id as? JsonPrimitive)?.contentOrNull } }.sorted(),
            )
        } catch (e: SerializationException) {
            ModelsFetch.Failure(LlmError.MalformedResponse("The model list is not valid JSON"))
        } catch (e: IllegalArgumentException) {
            ModelsFetch.Failure(LlmError.MalformedResponse("The model list is not a JSON object"))
        }
    }

    private fun buildRequest(
        request: LlmRequest,
        stream: Boolean,
    ): BuiltRequest {
        val capabilities = capabilitiesFor(request.model)
        val restricted = request.options.restrictTo(capabilities)
        restricted.dropped.forEach { Log.w(TAG, "Not sending ${it.parameter}: ${it.reason}") }

        val toolsAllowed = capabilities.toolCalling is Support.Supported
        val tools = if (toolsAllowed) toolConverter.selectDistinctTools(request.tools) else emptyList()
        val convertedTools =
            tools.mapNotNull { tool ->
                try {
                    toolConverter.convert(tool)
                } catch (e: IllegalArgumentException) {
                    Log.e(TAG, "Failed to convert tool ${tool.id}: ${e.message}", e)
                    null
                }
            }
        val declaredTools = tools.filter { tool -> convertedTools.any { it.toolName() == toolConverter.getToolName(tool) } }

        val messages =
            renderMessages(
                request.systemInstruction,
                TranscriptSanitizer.answerDanglingToolCalls(request.conversation),
                profile.id,
            ) { call ->
                call.functionId?.let { id -> declaredTools.find { it.id == id }?.let(toolConverter::getToolName) } ?: call.wireName
            }
        val options = restricted.options
        val limitName = (capabilities.outputLimit as? Support.Supported<OutputLimit>)?.detail?.wireName
        val standardBody =
            buildJsonObject {
                put("model", request.model)
                put("messages", JsonArray(messages))
                if (convertedTools.isNotEmpty()) {
                    put("tools", JsonArray(convertedTools))
                    options.parallelToolCalls?.let { put("parallel_tool_calls", it) }
                }
                options.temperature?.let { put("temperature", it) }
                options.topP?.let { put("top_p", it) }
                options.maxOutputTokens?.let { limit -> limitName?.let { put(it, limit) } }
                options.reasoningEffort?.let { put("reasoning_effort", it.wireValue) }
                if (stream) {
                    put("stream", true)
                    if (capabilities.supports(GenerationParameter.STREAM_USAGE)) {
                        put("stream_options", buildJsonObject { put("include_usage", true) })
                    }
                }
            }
        val body = JsonObject(standardBody + extensionFields(standardBody))
        Log.d(TAG, "Chat request: model=${request.model} messages=${messages.size} tools=${convertedTools.size} stream=$stream")
        return BuiltRequest(JSON.encodeToString(JsonElement.serializer(), body), declaredTools, restricted.dropped)
    }

    /** The profile's extra body fields, minus any the request already sets or the app reserves. */
    private fun extensionFields(standardBody: JsonObject): Map<String, JsonElement> =
        profile.extraBody.orEmpty().filterKeys { it !in standardBody && it !in ProviderProfileValidator.RESERVED_BODY_KEYS }

    private fun JsonObject.toolName(): String? = ((this["function"] as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull

    private fun HttpRequestBuilder.applyCommon(
        body: String,
        requestTimeoutMillis: Long,
    ) {
        applyHeaders()
        setBody(TextContent(body, ContentType.Application.Json))
        timeout {
            connectTimeoutMillis = profile.timeouts.connectMillis
            socketTimeoutMillis = profile.timeouts.readMillis
            this.requestTimeoutMillis = requestTimeoutMillis
        }
    }

    /** Custom headers first, so none of them can replace the credential header set last. */
    private fun HttpRequestBuilder.applyHeaders() {
        val authName = (profile.authHeader as? AuthHeader.Named)?.headerName ?: HttpHeaders.Authorization
        profile.customHeaders.forEach { (name, value) ->
            if (!name.equals(
                    authName,
                    ignoreCase = true,
                ) && name.lowercase() !in ProviderProfileValidator.AUTH_LIKE_HEADERS
            ) {
                header(name, value)
            }
        }
        configuration.apiKey?.let { key ->
            when (val auth = profile.authHeader) {
                AuthHeader.Bearer -> header(HttpHeaders.Authorization, "Bearer ${key.reveal()}")
                is AuthHeader.Named -> header(auth.headerName, key.reveal())
            }
        }
    }

    private fun url(path: String): String = "${configuration.baseUrl}/$path"

    private fun parseChunk(data: String): JsonObject? =
        try {
            (JSON.parseToJsonElement(data) as? JsonObject)?.takeUnless { it["error"] != null && it["choices"] == null }
        } catch (e: SerializationException) {
            Log.w(TAG, "Skipping an unparseable stream chunk")
            null
        }

    private fun HttpResponse.toError(text: String): LlmError =
        llmErrorForStatus(
            status.value,
            "OpenAI-compatible API error: $status - ${errorDetail(text, JSON)}",
            headers[HttpHeaders.RetryAfter],
        )

    private companion object {
        const val TAG = "OpenAiProvider"
        const val DONE_SENTINEL = "[DONE]"
        const val STREAM_REQUEST_TIMEOUT_FACTOR = 2
        const val DISCOVERY_TIMEOUT_MS = 30_000L
        const val HTTP_NOT_FOUND = 404
        const val HTTP_METHOD_NOT_ALLOWED = 405

        val JSON =
            Json {
                ignoreUnknownKeys = true
                explicitNulls = false
            }

        fun hostOf(baseUrl: String): String? = runCatching { java.net.URI(baseUrl).host?.lowercase() }.getOrNull()
    }
}
