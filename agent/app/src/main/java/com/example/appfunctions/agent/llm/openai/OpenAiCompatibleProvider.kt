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
import com.example.appfunctions.agent.domain.tools.ToolDeclaration
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.domain.tools.ToolRegistry
import com.example.appfunctions.agent.domain.tools.ToolSet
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
import com.example.appfunctions.agent.llm.core.ModelProbeResult
import com.example.appfunctions.agent.llm.core.NetworkFailureKind
import com.example.appfunctions.agent.llm.core.OutputLimit
import com.example.appfunctions.agent.llm.core.ProviderCapabilities
import com.example.appfunctions.agent.llm.core.Support
import com.example.appfunctions.agent.llm.core.TransportInfo
import com.example.appfunctions.agent.llm.mapping.ContextBudget
import com.example.appfunctions.agent.llm.mapping.TranscriptSanitizer
import com.example.appfunctions.agent.llm.mapping.llmErrorForStatus
import com.example.appfunctions.agent.llm.mapping.restrictTo
import com.example.appfunctions.agent.llm.transport.AttemptInfo
import com.example.appfunctions.agent.llm.transport.RetryDecision
import com.example.appfunctions.agent.llm.transport.RetryPolicy
import com.example.appfunctions.agent.llm.transport.classifyNetworkFailure
import com.example.appfunctions.agent.llm.transport.parseRetryAfter
import com.example.appfunctions.agent.llm.transport.retrying
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.io.readByteArray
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
import java.time.Duration
import kotlin.random.Random
import kotlin.time.TimeSource

/**
 * A Chat Completions server (OpenAI or compatible) behind the provider-neutral contract. The server
 * keeps no conversation, so every request carries the whole transcript.
 */
class OpenAiCompatibleProvider(
    private val configuration: ProviderConfiguration.OpenAiCompatible,
    private val httpClient: HttpClient,
    private val toolRenderer: OpenAiToolRenderer,
    private val retryPolicy: RetryPolicy = RetryPolicy(),
    private val random: Random = Random.Default,
    private val sleep: suspend (Duration) -> Unit = { delay(it.toMillis()) },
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
            strictSchemasEnabled = profile.toolCalling.strictSchemas,
            contextWindowTokens = profile.contextWindowHint,
        )

    override fun capabilitiesFor(model: String): ProviderCapabilities = capabilityResolver.resolve(model)

    override fun toolDeclarationSize(
        declaration: ToolDeclaration,
        strict: Boolean,
    ): Int = toolRenderer.render(declaration, strict).toString().length

    private class BuiltRequest(
        val body: String,
        val registry: ToolRegistry,
        val dropped: List<DroppedParameter>,
        val error: LlmError? = null,
    )

    /** What one HTTP exchange came to: a complete reply, or a failure to get one. */
    private sealed interface Attempt {
        class Replied(val reply: Reply) : Attempt

        class Failed(val error: LlmError) : Attempt
    }

    private class Reply(
        val status: Int,
        val contentType: String?,
        val text: String,
        val retryAfterHeader: String?,
        val locationHeader: String?,
    ) {
        val isSuccess: Boolean get() = status in 200..299
    }

    override suspend fun chat(request: LlmRequest): LlmResponse = chat(request, retryPolicy)

    private suspend fun chat(
        request: LlmRequest,
        policy: RetryPolicy,
    ): LlmResponse {
        credentialError?.let { return LlmResponse.Failure(it) }
        val built = buildRequest(request, stream = false)
        built.error?.let { return LlmResponse.Failure(it) }
        val wire = WireTrace()
        val attempt =
            retrying(policy, Duration.ofMillis(profile.timeouts.requestMillis), random, sleep) { info ->
                val result = send(HttpMethod.Post, "chat/completions", built.body, info)
                wire.attempted(info.number, (result as? Attempt.Replied)?.reply?.status)
                Log.d(TAG, "Chat completion attempt ${info.number}: ${result.describe()}")
                decide(result)
            }
        val reply =
            when (attempt) {
                is Attempt.Failed -> return LlmResponse.Failure(attempt.error, wire.info())
                is Attempt.Replied -> attempt.reply
            }
        return parseReply(reply, request, built).withTransport(wire.info())
    }

    /** The attempt count and last HTTP status of one request, for diagnostics. */
    private class WireTrace {
        private var attempts = 0
        private var status: Int? = null

        fun attempted(
            number: Int,
            httpStatus: Int?,
        ) {
            attempts = number
            status = httpStatus
        }

        fun info() = TransportInfo(httpStatus = status, attempts = attempts)
    }

    private fun LlmResponse.withTransport(info: TransportInfo): LlmResponse =
        when (this) {
            is LlmResponse.Success -> copy(transport = info)
            is LlmResponse.Failure -> copy(transport = info)
        }

    private fun parseReply(
        reply: Reply,
        request: LlmRequest,
        built: BuiltRequest,
    ): LlmResponse {
        if (!reply.isSuccess) return LlmResponse.Failure(reply.toError())
        val body =
            when (val parsed = parseJsonObject(reply)) {
                is Parsed.Failure -> return LlmResponse.Failure(parsed.error)
                is Parsed.Body -> parsed.json
            }
        errorInSuccessBody(body, reply.status)?.let { return LlmResponse.Failure(it) }
        legacyCompletionsError(body)?.let { return LlmResponse.Failure(it) }
        return parseChatCompletion(body, request.model, profile.id, built.registry, built.dropped)
    }

    private sealed interface StreamEnd {
        data object Completed : StreamEnd

        class Failed(val error: LlmError) : StreamEnd
    }

    override fun stream(request: LlmRequest): Flow<LlmStreamEvent> =
        flow {
            credentialError?.let {
                emit(LlmStreamEvent.Failed(it))
                return@flow
            }
            val built = buildRequest(request, stream = true)
            built.error?.let {
                emit(LlmStreamEvent.Failed(it))
                return@flow
            }
            val streamTimeoutMillis = profile.timeouts.requestMillis * STREAM_REQUEST_TIMEOUT_FACTOR
            var emittedAny = false
            val wire = WireTrace()
            val end =
                retrying(retryPolicy, Duration.ofMillis(streamTimeoutMillis), random, sleep) { info ->
                    wire.attempted(info.number, null)
                    try {
                        httpClient.prepareRequest(url("chat/completions")) {
                            method = HttpMethod.Post
                            applyCommon(built.body, info.remaining.toMillis().coerceAtLeast(1))
                        }.execute { response ->
                            wire.attempted(info.number, response.status.value)
                            if (response.status.value !in 200..299) {
                                val reply = response.readReply()
                                Log.d(TAG, "Chat stream attempt ${info.number}: ${reply.status}")
                                return@execute decideForReply(reply, StreamEnd.Failed(reply.toError()))
                            }
                            if (response.isPlainReply()) {
                                return@execute when (val parsed = parseReply(response.readReply(), request, built)) {
                                    is LlmResponse.Failure -> RetryDecision.Done(StreamEnd.Failed(parsed.error))
                                    is LlmResponse.Success -> {
                                        emittedAny = true
                                        emit(LlmStreamEvent.Completed(parsed.copy(transport = wire.info())))
                                        RetryDecision.Done(StreamEnd.Completed)
                                    }
                                }
                            }
                            val accumulator = StreamAccumulator()
                            var done = false
                            response.bodyAsChannel().lines().sseEvents().collect { data ->
                                if (done) return@collect
                                if (data.trim() == DONE_SENTINEL) {
                                    done = true
                                    return@collect
                                }
                                when (val parsed = parseChunk(data)) {
                                    ChunkParse.Blank -> Unit
                                    is ChunkParse.Failure -> throw StreamFailure(parsed.error)
                                    is ChunkParse.Chunk ->
                                        accumulator.accept(parsed.json).forEach {
                                            emittedAny = true
                                            emit(it)
                                        }
                                }
                            }
                            if (!done && accumulator.finishReason == null) {
                                return@execute RetryDecision.Done(
                                    StreamEnd.Failed(LlmError.MalformedResponse("The stream ended before the response was complete")),
                                )
                            }
                            emittedAny = true
                            emit(
                                LlmStreamEvent.Completed(
                                    LlmResponse.Success(
                                        turn =
                                            parseAssistantMessage(
                                                accumulator.assembledMessage(),
                                                request.model,
                                                profile.id,
                                                built.registry,
                                            ),
                                        finishReason = accumulator.finishReason.toFinishReason(),
                                        usage = accumulator.usage,
                                        warnings = built.dropped,
                                        transport = wire.info(),
                                    ),
                                ),
                            )
                            RetryDecision.Done(StreamEnd.Completed)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: StreamFailure) {
                        RetryDecision.Done(StreamEnd.Failed(e.error))
                    } catch (e: MalformedStreamException) {
                        RetryDecision.Done(StreamEnd.Failed(LlmError.MalformedResponse(e.message.orEmpty())))
                    } catch (e: ResponseTooLargeException) {
                        RetryDecision.Done(
                            StreamEnd.Failed(
                                LlmError.MalformedResponse("The response is larger than ${MAX_BODY_BYTES / BYTES_PER_MIB} MiB"),
                            ),
                        )
                    } catch (e: Exception) {
                        val error = classifyNetworkFailure(e)
                        Log.d(TAG, "Chat stream attempt ${info.number}: ${error.kind}")
                        if (emittedAny) RetryDecision.Done(StreamEnd.Failed(error)) else decideForFailure(error, StreamEnd.Failed(error))
                    }
                }
            if (end is StreamEnd.Failed) emit(LlmStreamEvent.Failed(end.error, wire.info()))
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
                RetryPolicy.NONE,
            )
        return when (response) {
            is LlmResponse.Failure -> ConnectionTestResult.Failure(response.error)
            is LlmResponse.Success -> ConnectionTestResult.Success(start.elapsedNow().inWholeMilliseconds)
        }
    }

    override suspend fun probeModels(): ModelProbeResult =
        when (val models = fetchModels()) {
            is ModelsFetch.Failure -> ModelProbeResult.Failure(models.error)
            is ModelsFetch.Listed -> ModelProbeResult.Listed(models.ids)
            ModelsFetch.NotAvailable -> ModelProbeResult.NotListed
        }

    override suspend fun probe(request: LlmRequest): LlmResponse = chat(request, RetryPolicy.NONE)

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

    /** One attempt on purpose: a misconfigured profile should show its error at once, not after backoff. */
    private suspend fun fetchModels(): ModelsFetch {
        credentialError?.let { return ModelsFetch.Failure(it) }
        val timeout = Duration.ofMillis(minOf(DISCOVERY_TIMEOUT_MS, profile.timeouts.requestMillis))
        val reply =
            when (val attempt = send(HttpMethod.Get, "models", null, AttemptInfo(1, timeout))) {
                is Attempt.Failed -> return ModelsFetch.Failure(attempt.error)
                is Attempt.Replied -> attempt.reply
            }
        if (reply.status == HTTP_NOT_FOUND || reply.status == HTTP_METHOD_NOT_ALLOWED) return ModelsFetch.NotAvailable
        if (!reply.isSuccess) return ModelsFetch.Failure(reply.toError())
        val body =
            when (val parsed = parseJsonObject(reply, "The model list")) {
                is Parsed.Failure -> return ModelsFetch.Failure(parsed.error)
                is Parsed.Body -> parsed.json
            }
        val data = body["data"] as? JsonArray
        return ModelsFetch.Listed(
            data.orEmpty().mapNotNull { (it as? JsonObject)?.get("id")?.let { id -> (id as? JsonPrimitive)?.contentOrNull } }.sorted(),
        )
    }

    private fun buildRequest(
        request: LlmRequest,
        stream: Boolean,
    ): BuiltRequest {
        val capabilities = capabilitiesFor(request.model)
        val restricted = request.options.restrictTo(capabilities)
        restricted.dropped.forEach { Log.w(TAG, "Not sending ${it.parameter}: ${it.reason}") }

        val toolsAllowed = capabilities.toolCalling is Support.Supported
        val toolSet = if (toolsAllowed) request.toolSet else ToolSet.NONE
        val registry = toolSet.registry
        val convertedTools = registry.declarations.map { toolRenderer.render(it, strict = it.ref in toolSet.strictEligible) }

        val answered = TranscriptSanitizer.answerDanglingToolCalls(request.conversation)
        val fixedChars =
            ContextBudget.weightedLength(request.systemInstruction) +
                convertedTools.sumOf {
                    ContextBudget.weightedLength(it.toString())
                }
        val fit =
            request.maxContextChars?.let {
                ContextBudget.fit(
                    answered,
                    fixedChars,
                    it,
                )
            } ?: ContextBudget.Fit.Fits(answered, omitted = false)
        val conversation =
            when (fit) {
                is ContextBudget.Fit.Fits -> fit.conversation
                is ContextBudget.Fit.TooLarge ->
                    return BuiltRequest(
                        body = "",
                        registry = registry,
                        dropped = restricted.dropped,
                        error =
                            LlmError.InvalidRequest(
                                "The request is about ${fit.neededChars} characters, over the limit of ${fit.maxChars}, " +
                                    "even without the earlier conversation. Start a new thread, or raise the context limit.",
                            ),
                    )
            }
        val systemInstruction =
            if (fit is ContextBudget.Fit.Fits && fit.omitted) {
                request.systemInstruction + "\nEarlier parts of this conversation were left out to fit the context limit."
            } else {
                request.systemInstruction
            }
        val messages =
            renderMessages(
                systemInstruction,
                conversation,
                profile.id,
            ) { call ->
                val ref = call.packageName?.let { pkg -> call.functionId?.let { id -> ToolRef(pkg, id) } }
                ref?.let(registry::aliasFor) ?: capabilities.toolNaming.sanitize(call.wireName)
            }
        val options = restricted.options
        val limitName = (capabilities.outputLimit as? Support.Supported<OutputLimit>)?.detail?.wireName
        val standardBody =
            buildJsonObject {
                put("model", request.model)
                put("messages", JsonArray(messages))
                if (convertedTools.isNotEmpty()) {
                    put("tools", JsonArray(convertedTools))
                    if (profile.toolCalling.sendToolChoice) put("tool_choice", "auto")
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
        return BuiltRequest(JSON.encodeToString(JsonElement.serializer(), body), registry, restricted.dropped)
    }

    /** The profile's extra body fields, minus any the request already sets or the app reserves. */
    private fun extensionFields(standardBody: JsonObject): Map<String, JsonElement> =
        profile.extraBody.orEmpty().filterKeys { it !in standardBody && it !in ProviderProfileValidator.RESERVED_BODY_KEYS }

    private fun HttpRequestBuilder.applyCommon(
        body: String,
        requestTimeoutMillis: Long,
    ) {
        applyHeaders()
        setBody(TextContent(body, ContentType.Application.Json))
        applyTimeouts(requestTimeoutMillis)
    }

    private fun HttpRequestBuilder.applyTimeouts(requestTimeoutMillis: Long) {
        timeout {
            connectTimeoutMillis = profile.timeouts.connectMillis
            socketTimeoutMillis = profile.timeouts.readMillis
            this.requestTimeoutMillis = requestTimeoutMillis
        }
    }

    /**
     * Custom headers first, so none of them can replace the credential header set last. Anything that
     * would corrupt the request (transport headers, bad names or values) is dropped here even though
     * the validator rejects it, because a thread can still hold a profile saved before those rules.
     */
    private fun HttpRequestBuilder.applyHeaders() {
        val authName =
            when (val auth = profile.authHeader) {
                is AuthHeader.Named -> auth.headerName
                is AuthHeader.Custom -> auth.headerName
                AuthHeader.Bearer, AuthHeader.None -> HttpHeaders.Authorization
            }
        profile.customHeaders.forEach { (name, value) ->
            val sendable =
                ProviderProfileValidator.isValidHeaderName(name) &&
                    ProviderProfileValidator.isValidHeaderValue(value) &&
                    !name.equals(authName, ignoreCase = true) &&
                    name.lowercase() !in ProviderProfileValidator.AUTH_LIKE_HEADERS &&
                    !ProviderProfileValidator.isTransportHeader(name)
            if (sendable) header(name, value) else Log.w(TAG, "Not sending custom header '${name.take(MAX_LOGGED_HEADER_NAME)}'")
        }
        val credentialName = ProviderProfileValidator.credentialHeaderName(profile.authHeader)
        configuration.secretHeaders.forEach { (name, secret) ->
            val value = secret.reveal()
            val sendable =
                ProviderProfileValidator.isValidHeaderName(name) &&
                    ProviderProfileValidator.isValidHeaderValue(value) &&
                    !name.equals(credentialName, ignoreCase = true) &&
                    !ProviderProfileValidator.isTransportHeader(name)
            if (sendable) header(name, value) else Log.w(TAG, "Not sending secret header '${name.take(MAX_LOGGED_HEADER_NAME)}'")
        }
        val key = configuration.apiKey?.reveal() ?: return
        when (val auth = profile.authHeader) {
            AuthHeader.Bearer -> header(HttpHeaders.Authorization, "Bearer $key")
            is AuthHeader.Named -> header(auth.headerName, key)
            is AuthHeader.Custom -> header(auth.headerName, auth.valuePrefix + key)
            AuthHeader.None -> Unit
        }
    }

    /** A stored key with a line break or other control character can't go in a header; say so instead of failing obscurely. */
    private val credentialError: LlmError? =
        configuration.apiKey?.takeIf { profile.authHeader != AuthHeader.None }?.let { key ->
            if (ProviderProfileValidator.isValidHeaderValue(key.reveal())) {
                null
            } else {
                LlmError.InvalidRequest("The stored API key contains characters that can't be sent in a header. Enter it again.")
            }
        }

    private fun url(path: String): String = "${configuration.baseUrl}/$path"

    /** Sends one request and reads its whole reply, so a failure while reading the body is classified like any other. */
    private suspend fun send(
        method: HttpMethod,
        path: String,
        body: String?,
        info: AttemptInfo,
    ): Attempt =
        try {
            val response =
                httpClient.prepareRequest(url(path)) {
                    this.method = method
                    if (body != null) {
                        applyCommon(body, info.remaining.toMillis().coerceAtLeast(1))
                    } else {
                        applyHeaders()
                        applyTimeouts(info.remaining.toMillis().coerceAtLeast(1))
                    }
                }.execute { it.readReply() }
            Attempt.Replied(response)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ResponseTooLargeException) {
            Attempt.Failed(LlmError.MalformedResponse("The response is larger than ${MAX_BODY_BYTES / BYTES_PER_MIB} MiB"))
        } catch (e: Exception) {
            Attempt.Failed(classifyNetworkFailure(e))
        }

    private class ResponseTooLargeException : Exception()

    private suspend fun HttpResponse.readReply(): Reply {
        val bytes = bodyAsChannel().readRemaining(MAX_BODY_BYTES + 1L).readByteArray()
        if (bytes.size > MAX_BODY_BYTES) throw ResponseTooLargeException()
        return Reply(
            status = status.value,
            contentType = headers[HttpHeaders.ContentType],
            text = String(bytes, Charsets.UTF_8),
            retryAfterHeader = headers[HttpHeaders.RetryAfter],
            locationHeader = headers[HttpHeaders.Location],
        )
    }

    private fun Attempt.describe(): String =
        when (this) {
            is Attempt.Replied -> "${reply.status} (${reply.text.length} chars)"
            is Attempt.Failed -> error.javaClass.simpleName
        }

    private fun decide(attempt: Attempt): RetryDecision<Attempt> =
        when (attempt) {
            is Attempt.Replied -> decideForReply(attempt.reply, attempt)
            is Attempt.Failed -> (attempt.error as? LlmError.Network)?.let { decideForFailure(it, attempt) } ?: RetryDecision.Done(attempt)
        }

    /** 408, 429 (unless the quota is spent) and 5xx other than 501 are worth repeating; authentication and other client errors never are. */
    private fun <T> decideForReply(
        reply: Reply,
        value: T,
    ): RetryDecision<T> {
        val transient =
            when (reply.status) {
                HTTP_REQUEST_TIMEOUT, HTTP_BAD_GATEWAY, HTTP_UNAVAILABLE, HTTP_GATEWAY_TIMEOUT, HTTP_INTERNAL_ERROR -> true
                HTTP_TOO_MANY_REQUESTS -> !isQuotaExhausted(reply.text)
                else -> false
            }
        return if (transient) RetryDecision.Retry(value, parseRetryAfter(reply.retryAfterHeader)) else RetryDecision.Done(value)
    }

    /** Only failures that happen before a connection is up, or a server that goes quiet, are retried; TLS and request timeouts are not. */
    private fun <T> decideForFailure(
        error: LlmError.Network,
        value: T,
    ): RetryDecision<T> =
        when (error.kind) {
            NetworkFailureKind.DNS, NetworkFailureKind.CONNECT, NetworkFailureKind.SOCKET_TIMEOUT -> RetryDecision.Retry(value)
            NetworkFailureKind.TLS, NetworkFailureKind.REQUEST_TIMEOUT, NetworkFailureKind.OTHER -> RetryDecision.Done(value)
        }

    private fun isQuotaExhausted(body: String): Boolean {
        val error = (runCatching { JSON.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.get("error") as? JsonObject ?: return false
        val markers = listOf("code", "type").mapNotNull { (error[it] as? JsonPrimitive)?.contentOrNull?.lowercase() }
        return markers.any { it == "insufficient_quota" || it.startsWith("billing") }
    }

    private sealed interface Parsed {
        class Body(val json: JsonObject) : Parsed

        class Failure(val error: LlmError) : Parsed
    }

    private fun parseJsonObject(
        reply: Reply,
        subject: String = "The response",
    ): Parsed {
        val looksLikeHtml = reply.contentType?.contains("html", ignoreCase = true) == true || reply.text.trimStart().startsWith("<")
        if (looksLikeHtml) {
            return Parsed.Failure(
                LlmError.MalformedResponse("$subject is a web page, not JSON. A proxy, captive portal or wrong base URL may be answering."),
            )
        }
        return try {
            Parsed.Body(JSON.parseToJsonElement(reply.text).jsonObject)
        } catch (e: SerializationException) {
            Parsed.Failure(LlmError.MalformedResponse("$subject is not valid JSON"))
        } catch (e: IllegalArgumentException) {
            Parsed.Failure(LlmError.MalformedResponse("$subject is not a JSON object"))
        }
    }

    /** Some gateways answer 200 with an error object; report the error instead of "no choices". */
    private fun errorInSuccessBody(
        body: JsonObject,
        status: Int,
    ): LlmError? {
        val error = body["error"]?.takeIf { it !is kotlinx.serialization.json.JsonNull } ?: return null
        if (body["choices"] != null) return null
        val detail = "OpenAI-compatible API error: ${errorDetail(body.toString(), JSON)}"
        val code = ((error as? JsonObject)?.get("code") as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        return if (code != null && code in HTTP_CLIENT_ERROR_MIN..HTTP_SERVER_ERROR_MAX) {
            llmErrorForStatus(
                code,
                detail,
            )
        } else {
            LlmError.InvalidRequest("$detail ($status)")
        }
    }

    private fun legacyCompletionsError(body: JsonObject): LlmError? {
        val first = (body["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        if (first["message"] != null || first["text"] == null) return null
        return LlmError.Unsupported("a legacy Completions response; point the base URL at a Chat Completions endpoint")
    }

    private class StreamFailure(val error: LlmError) : Exception()

    private sealed interface ChunkParse {
        class Chunk(val json: JsonObject) : ChunkParse

        data object Blank : ChunkParse

        class Failure(val error: LlmError) : ChunkParse
    }

    /** A chunk that can't be read is a failure, not something to skip: it may have carried part of a tool call's arguments. */
    private fun parseChunk(data: String): ChunkParse {
        if (data.isBlank()) return ChunkParse.Blank
        val element =
            try {
                JSON.parseToJsonElement(data)
            } catch (e: SerializationException) {
                return ChunkParse.Failure(LlmError.MalformedResponse("The stream contained an event that is not valid JSON"))
            }
        val chunk =
            element as? JsonObject ?: return ChunkParse.Failure(
                LlmError.MalformedResponse("The stream contained an event that is not a JSON object"),
            )
        errorInSuccessBody(chunk, HTTP_OK)?.let { return ChunkParse.Failure(it) }
        return ChunkParse.Chunk(chunk)
    }

    /** A server that ignored `stream: true` answers with the whole completion (or an error page) instead of events. */
    private fun HttpResponse.isPlainReply(): Boolean {
        val type = headers[HttpHeaders.ContentType]?.lowercase() ?: return false
        return "event-stream" !in type && ("json" in type || "html" in type)
    }

    private fun Reply.toError(): LlmError {
        val hint = if (status == HTTP_NOT_FOUND) " (check the base URL and the model name)" else ""
        val statusText = HttpStatusCode.fromValue(status)
        val error =
            llmErrorForStatus(
                status,
                "OpenAI-compatible API error: $statusText - ${errorDetail(text, JSON)}$hint",
                retryAfterHeader,
                locationHeader,
            )
        return if (error is LlmError.RateLimited) error.copy(quotaExhausted = isQuotaExhausted(text)) else error
    }

    private companion object {
        const val TAG = "OpenAiProvider"
        const val DONE_SENTINEL = "[DONE]"
        const val STREAM_REQUEST_TIMEOUT_FACTOR = 2
        const val DISCOVERY_TIMEOUT_MS = 30_000L
        const val HTTP_OK = 200
        const val HTTP_NOT_FOUND = 404
        const val HTTP_METHOD_NOT_ALLOWED = 405
        const val HTTP_REQUEST_TIMEOUT = 408
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val HTTP_INTERNAL_ERROR = 500
        const val HTTP_BAD_GATEWAY = 502
        const val HTTP_UNAVAILABLE = 503
        const val HTTP_GATEWAY_TIMEOUT = 504
        const val HTTP_CLIENT_ERROR_MIN = 400
        const val HTTP_SERVER_ERROR_MAX = 599
        const val BYTES_PER_MIB = 1024 * 1024
        const val MAX_BODY_BYTES = 8 * BYTES_PER_MIB
        const val MAX_LOGGED_HEADER_NAME = 64

        val JSON =
            Json {
                ignoreUnknownKeys = true
                explicitNulls = false
            }

        fun hostOf(baseUrl: String): String? = runCatching { java.net.URI(baseUrl).host?.lowercase() }.getOrNull()
    }
}
