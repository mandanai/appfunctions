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
import com.example.appfunctions.agent.data.ServiceTier
import com.example.appfunctions.agent.domain.AgentSystemInstruction
import com.example.appfunctions.agent.domain.LlmResponsePart
import com.example.appfunctions.agent.domain.ToolOutput
import com.example.appfunctions.agent.domain.toArgumentsMap
import com.example.appfunctions.agent.domain.tools.ToolDeclaration
import com.example.appfunctions.agent.domain.tools.ToolSet
import com.example.appfunctions.agent.llm.configuration.ProviderTimeouts
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.llm.core.ModelInfo
import com.example.appfunctions.agent.llm.core.TokenUsage
import com.example.appfunctions.agent.llm.mapping.llmErrorForStatus
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GeminiProviderImpl
    @Inject
    constructor(
        private val httpClient: HttpClient,
        private val toolRenderer: GeminiToolRenderer,
    ) {
        val defaultModelName: String = DEFAULT_MODEL_NAME

        /** Lists the Gemini models that can run the agent's chat with function calling, in API order. */
        suspend fun discoverModels(
            apiKey: String?,
            timeouts: ProviderTimeouts = ProviderTimeouts(),
        ): ModelDiscoveryResult {
            if (apiKey.isNullOrBlank()) {
                return ModelDiscoveryResult.Failure(LlmError.NotConfigured("Gemini API key is missing"))
            }

            val response: HttpResponse =
                try {
                    httpClient.get(GEMINI_MODELS_URL) {
                        header(HEADER_API_KEY, apiKey)
                        applyTimeouts(timeouts)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to fetch Gemini models: ${e.message}")
                    return ModelDiscoveryResult.Failure(LlmError.Network("Network error: ${e.message}", e))
                }

            val responseBodyText = response.bodyAsText()
            if (response.status.value !in 200..299) {
                Log.w(
                    TAG,
                    "Gemini models API error: ${response.status} - $responseBodyText",
                )
                return ModelDiscoveryResult.Failure(
                    llmErrorForStatus(
                        response.status.value,
                        "Gemini API error: ${response.status} - $responseBodyText",
                        response.headers[HttpHeaders.RetryAfter],
                    ),
                )
            }

            return try {
                val jsonResponse = Json.parseToJsonElement(responseBodyText).jsonObject
                val modelsArray =
                    jsonResponse[KEY_MODELS]?.jsonArray ?: return ModelDiscoveryResult.Success(emptyList())

                ModelDiscoveryResult.Success(
                    modelsArray
                        .mapNotNull { element ->
                            val modelObj = element.jsonObject
                            val rawName =
                                modelObj[KEY_NAME]?.jsonPrimitive?.contentOrNull
                                    ?: return@mapNotNull null
                            val modelId = rawName.removePrefix(MODEL_NAME_PREFIX)
                            val supportedMethods =
                                modelObj[KEY_SUPPORTED_GENERATION_METHODS]
                                    ?.jsonArray
                                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }

                            // Require "generateContent" to filter out non-generative models (e.g. embeddings).
                            val supportsGenerateContent =
                                supportedMethods == null ||
                                    VALUE_GENERATE_CONTENT in supportedMethods

                            if (modelId.startsWith(GEMINI_MODEL_PREFIX) &&
                                supportsGenerateContent &&
                                !isSpecializedModel(modelId)
                            ) {
                                ModelInfo(modelId)
                            } else {
                                null
                            }
                        }
                        .distinct(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to parse Gemini models response", e)
                ModelDiscoveryResult.Failure(LlmError.MalformedResponse("Failed to parse Gemini models response"))
            }
        }

        private fun HttpRequestBuilder.applyTimeouts(timeouts: ProviderTimeouts) {
            timeout {
                connectTimeoutMillis = timeouts.connectMillis
                socketTimeoutMillis = timeouts.readMillis
                requestTimeoutMillis = timeouts.requestMillis
            }
        }

        /**
         * Whether [modelId] belongs to one of [SPECIALIZED_MODEL_NAME_PARTS]: models that support
         * `generateContent` but aren't meant for chat with function calling.
         */
        private fun isSpecializedModel(modelId: String): Boolean =
            SPECIALIZED_MODEL_NAME_PARTS.any { part -> "-$modelId-".contains("-$part-") }

        /** The characters [declaration] takes up in a request. */
        fun toolDeclarationSize(declaration: ToolDeclaration): Int = toolRenderer.render(declaration).toString().length

        internal suspend fun generateResponse(
            previousInteractionId: String?,
            input: GeminiInput,
            toolSet: ToolSet,
            apiKey: String,
            modelName: String,
            serviceTier: ServiceTier = ServiceTier.STANDARD,
            systemInstruction: String = AgentSystemInstruction.build(),
            timeouts: ProviderTimeouts = ProviderTimeouts(),
        ): GeminiInteractionResult {
            val convertedTools =
                toolSet.registry.declarations.map { declaration ->
                    buildJsonObject {
                        put(KEY_TYPE, JsonPrimitive(VALUE_FUNCTION))
                        toolRenderer.render(declaration).forEach { (key, value) -> put(key, value) }
                    }
                }

            val requestBody =
                buildJsonObject {
                    put(KEY_MODEL, JsonPrimitive(modelName))

                    serviceTier.apiValue?.let { tierValue ->
                        put(KEY_SERVICE_TIER, JsonPrimitive(tierValue))
                    }

                    put(KEY_SYSTEM_INSTRUCTION, JsonPrimitive(systemInstruction))

                    when (input) {
                        is GeminiInput.ToolResponse -> {
                            val inputElement =
                                buildJsonArray {
                                    input.outputs.forEach { output ->
                                        val mappedName = output.wireName ?: output.functionId

                                        add(
                                            buildJsonObject {
                                                put("type", "function_result")
                                                put("name", mappedName)
                                                if (output.callId.isNotEmpty()) {
                                                    put("call_id", output.callId)
                                                }
                                                put("result", functionResult(output, modelName))
                                            },
                                        )
                                    }
                                }
                            put(KEY_INPUT, inputElement)
                        }
                        is GeminiInput.UserMessage -> {
                            put(KEY_INPUT, JsonPrimitive(input.text))
                        }
                    }

                    if (convertedTools.isNotEmpty()) {
                        put(KEY_TOOLS, JsonArray(convertedTools))
                    }

                    if (previousInteractionId != null) {
                        put(KEY_PREVIOUS_INTERACTION_ID, JsonPrimitive(previousInteractionId))
                    }
                }

            Log.d(TAG, "Gemini Request Body: ${requestBody.redactImageData()}")

            val response: HttpResponse =
                try {
                    httpClient.post(GEMINI_INTERACTIONS_URL) {
                        contentType(ContentType.Application.Json)
                        header(HEADER_API_KEY, apiKey)
                        header(HEADER_API_REVISION, VALUE_API_REVISION)
                        applyTimeouts(timeouts)
                        setBody(requestBody)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return GeminiInteractionResult.Error("Network error: ${e.message}", LlmError.Network("Network error: ${e.message}", e))
                }

            val responseBodyText = response.bodyAsText()
            Log.d(TAG, "Gemini Response Body: $responseBodyText")

            if (response.status.value !in 200..299) {
                val message = "Gemini API error: ${response.status} - $responseBodyText"
                return GeminiInteractionResult.Error(
                    message,
                    llmErrorForStatus(response.status.value, message, response.headers[HttpHeaders.RetryAfter]),
                )
            }

            return try {
                parseInteraction(responseBodyText, toolSet, serviceTier)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Unexpected Gemini response shape: ${e.message}")
                GeminiInteractionResult.Error(
                    "Gemini returned a response that could not be parsed",
                    LlmError.MalformedResponse("Gemini returned a response that could not be parsed"),
                )
            }
        }

        private fun parseInteraction(
            responseBodyText: String,
            toolSet: ToolSet,
            serviceTier: ServiceTier,
        ): GeminiInteractionResult {
            val jsonResponse = Json.parseToJsonElement(responseBodyText).jsonObject

            // The Interactions API reports the served tier in the response body
            // (KEY_SERVICE_TIER), not in a response header.
            val servedServiceTier = (jsonResponse[KEY_SERVICE_TIER] as? JsonPrimitive)?.contentOrNull
            Log.d(
                TAG,
                "Requested service_tier=${serviceTier.apiValue ?: "standard"}, " +
                    "served ($KEY_SERVICE_TIER)=${servedServiceTier ?: "unknown"}",
            )
            if (serviceTier == ServiceTier.PRIORITY &&
                servedServiceTier != null &&
                servedServiceTier != ServiceTier.PRIORITY.apiValue
            ) {
                Log.w(
                    TAG,
                    "Priority request was downgraded to '$servedServiceTier' " +
                        "(priority quota likely exhausted).",
                )
            }

            val newInteractionId =
                jsonResponse[KEY_ID]?.jsonPrimitive?.content
                    ?: return GeminiInteractionResult.Error("Missing interaction ID in response")
            val steps = jsonResponse[KEY_STEPS]?.jsonArray

            val parts = mutableListOf<LlmResponsePart>()

            if (steps != null) {
                for (step in steps) {
                    val stepObj = step.jsonObject
                    val stepType = stepObj[KEY_TYPE]?.jsonPrimitive?.content

                    if (stepType == VALUE_MODEL_OUTPUT) {
                        val content = stepObj[KEY_CONTENT]?.jsonArray
                        if (content != null) {
                            for (part in content) {
                                val partObj = part.jsonObject
                                val partType = partObj[KEY_TYPE]?.jsonPrimitive?.content
                                if (partType == VALUE_TEXT) {
                                    val text = partObj[KEY_TEXT]?.jsonPrimitive?.content
                                    if (text != null) {
                                        parts.add(LlmResponsePart.Text(text))
                                    }
                                }
                            }
                        }
                    } else if (stepType == VALUE_FUNCTION_CALL) {
                        val name =
                            stepObj[KEY_NAME]?.jsonPrimitive?.content
                                ?: return GeminiInteractionResult.Error("Called function without a name")
                        val callId =
                            stepObj["id"]?.jsonPrimitive?.content
                                ?: return GeminiInteractionResult.Error(
                                    "Function call missing call_id in response",
                                )
                        val matchingTool = toolSet.registry.resolve(name)
                        if (matchingTool == null) {
                            // Let the caller answer with a recoverable error instead of failing the
                            // whole turn (e.g. the model called a function it saw earlier in the
                            // conversation that is not declared in this request).
                            parts.add(LlmResponsePart.UnknownToolCall(name = name, callId = callId))
                            continue
                        }

                        val rawArguments = stepObj[KEY_ARGUMENTS]
                        if (rawArguments != null && rawArguments !is JsonObject && rawArguments !is JsonNull) {
                            parts.add(
                                LlmResponsePart.InvalidToolCallArguments(
                                    name = name,
                                    callId = callId,
                                    reason = "arguments are not a JSON object",
                                ),
                            )
                            continue
                        }

                        val packageName = matchingTool.ref.packageName
                        val functionId = matchingTool.ref.functionId

                        val argumentsMap = (rawArguments as? JsonObject).toArgumentsMap()
                        parts.add(
                            LlmResponsePart.ToolCall(
                                packageName = packageName,
                                functionId = functionId,
                                arguments = argumentsMap,
                                callId = callId,
                            ),
                        )
                    } else {
                        Log.d(TAG, "Unsupported step type: $stepType")
                    }
                }
            }

            return GeminiInteractionResult.Success(
                interactionId = newInteractionId,
                parts = parts,
                usage = jsonResponse.tokenUsage(),
            )
        }

        /**
         * Builds the result of a `function_result`: the result text, followed by the images the
         * function returned. An image the model doesn't take in function results is replaced by a
         * note, because it would make the API reject the whole request: Gemini takes images in
         * function results only from Gemini 3 on, and only as PNG, JPEG or WebP.
         */
        private fun functionResult(
            output: ToolOutput,
            modelName: String,
        ): JsonElement {
            if (output.images.isEmpty()) {
                return JsonPrimitive(output.result)
            }
            if (PRE_GEMINI_3_MODEL_NAME.containsMatchIn(modelName)) {
                // Older models get the plain string result that every model takes, with a note per image.
                val notes =
                    output.images.joinToString(separator = "") { image ->
                        "\nAn image of type ${image.mimeType} was not attached because the model doesn't support images " +
                            "in function results."
                    }
                return JsonPrimitive(output.result + notes)
            }
            return buildJsonArray {
                add(textContent(output.result))
                for (image in output.images) {
                    if (image.mimeType in SUPPORTED_IMAGE_MIME_TYPES) {
                        add(
                            buildJsonObject {
                                put(KEY_TYPE, VALUE_IMAGE)
                                put(KEY_MIME_TYPE, image.mimeType)
                                put(KEY_DATA, Base64.getEncoder().encodeToString(image.data))
                            },
                        )
                    } else {
                        add(textContent("An image of type ${image.mimeType} was not attached because the model doesn't support it."))
                    }
                }
            }
        }

        private fun textContent(text: String): JsonObject =
            buildJsonObject {
                put(KEY_TYPE, VALUE_TEXT)
                put(KEY_TEXT, text)
            }

        /**
         * Returns a copy of this JSON to log, with the base64 data of each image replaced by its
         * length, so that logging a request doesn't copy megabytes of image data.
         */
        private fun JsonElement.redactImageData(): JsonElement =
            when (this) {
                is JsonArray -> JsonArray(map { it.redactImageData() })
                is JsonObject -> {
                    val data = this[KEY_DATA]
                    if (this[KEY_TYPE] == JsonPrimitive(VALUE_IMAGE) && data is JsonPrimitive) {
                        JsonObject(this + (KEY_DATA to JsonPrimitive("<${data.content.length} base64 characters>")))
                    } else {
                        JsonObject(mapValues { (_, value) -> value.redactImageData() })
                    }
                }
                else -> this
            }

        companion object {
            private const val GEMINI_INTERACTIONS_URL =
                "https://generativelanguage.googleapis.com/v1beta/interactions"
            private const val GEMINI_MODELS_URL =
                "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100"
            private const val TAG = "GeminiProvider"

            private const val KEY_MODELS = "models"
            private const val KEY_SUPPORTED_GENERATION_METHODS = "supportedGenerationMethods"
            private const val VALUE_GENERATE_CONTENT = "generateContent"
            private const val MODEL_NAME_PREFIX = "models/"
            private const val GEMINI_MODEL_PREFIX = "gemini-"

            /**
             * Name parts of Gemini model families that support `generateContent` but aren't meant for
             * chat with function calling: speech generation, image generation, transcription, Omni
             * media generation, robotics, computer use, and Live and native audio. A model is hidden
             * when one of them appears as whole `-`-separated parts of its name, so that new general
             * models keep appearing without code changes.
             */
            private val SPECIALIZED_MODEL_NAME_PARTS =
                listOf("tts", "image", "nano-banana", "transcribe", "omni", "robotics", "computer-use", "live", "audio")

            /**
             * The model for new threads while the API lists it. The `-latest` alias follows the current
             * Flash model, where a pinned version can be retired or run out of capacity.
             */
            private const val DEFAULT_MODEL_NAME = "gemini-flash-latest"

            private const val KEY_MODEL = "model"
            private const val KEY_SERVICE_TIER = "service_tier"
            private const val KEY_INPUT = "input"
            private const val KEY_TOOLS = "tools"
            private const val KEY_TYPE = "type"
            private const val VALUE_FUNCTION = "function"
            private const val KEY_PREVIOUS_INTERACTION_ID = "previous_interaction_id"
            private const val KEY_SYSTEM_INSTRUCTION = "system_instruction"
            private const val HEADER_API_KEY = "x-goog-api-key"
            private const val KEY_ID = "id"
            private const val KEY_STEPS = "steps"
            private const val KEY_CONTENT = "content"
            private const val VALUE_MODEL_OUTPUT = "model_output"
            private const val VALUE_TEXT = "text"
            private const val KEY_TEXT = "text"
            private const val VALUE_FUNCTION_CALL = "function_call"
            private const val KEY_NAME = "name"
            private const val KEY_ARGUMENTS = "arguments"
            private const val HEADER_API_REVISION = "Api-Revision"
            private const val VALUE_API_REVISION = "2026-05-20"
            private const val VALUE_IMAGE = "image"
            private const val KEY_MIME_TYPE = "mime_type"
            private const val KEY_DATA = "data"

            /** Image formats Gemini accepts in function results. */
            internal val SUPPORTED_IMAGE_MIME_TYPES = setOf("image/png", "image/jpeg", "image/webp")

            /** Names of Gemini 1 and 2 models, which don't accept images in function results. */
            internal val PRE_GEMINI_3_MODEL_NAME = Regex("^gemini-[12][.-]")
        }
    }

/**
 * The token counts of a response, read from its `usage` object. Gemini has named these differently across
 * its APIs, so every spelling seen is accepted; nothing is guessed when none is there.
 */
internal fun JsonObject.tokenUsage(): TokenUsage? {
    val usage = (this["usage"] ?: this["usage_metadata"] ?: this["usageMetadata"]) as? JsonObject ?: return null

    fun count(vararg names: String): Int? = names.firstNotNullOfOrNull { (usage[it] as? JsonPrimitive)?.intOrNull }
    val prompt = count("total_input_tokens", "input_tokens", "prompt_token_count", "promptTokenCount")
    val completion = count("total_output_tokens", "output_tokens", "candidates_token_count", "candidatesTokenCount")
    val total = count("total_tokens", "total_token_count", "totalTokenCount")
    return if (prompt == null && completion == null && total == null) null else TokenUsage(prompt, completion, total)
}
