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
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.ServiceTier
import com.example.appfunctions.agent.domain.LlmResponsePart
import com.example.appfunctions.agent.domain.ToolOutput
import com.example.appfunctions.agent.domain.tools.ToolDeclaration
import com.example.appfunctions.agent.domain.tools.ToolNamingPolicy
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.domain.tools.ToolRegistry
import com.example.appfunctions.agent.domain.tools.ToolSet
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ToolCallingMode
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConnectionTestResult
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.FinishReason
import com.example.appfunctions.agent.llm.core.GenerationParameter
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.core.LlmRequest
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.llm.core.ProviderCapabilities
import com.example.appfunctions.agent.llm.core.ProviderOrigin
import com.example.appfunctions.agent.llm.core.SUPPORTED
import com.example.appfunctions.agent.llm.core.Support
import com.example.appfunctions.agent.llm.core.TransportInfo
import com.example.appfunctions.agent.llm.core.isSupported
import com.example.appfunctions.agent.llm.mapping.ContextBudget
import com.example.appfunctions.agent.llm.mapping.restrictTo
import com.example.appfunctions.agent.llm.mapping.toJsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlin.time.TimeSource

/** Key of the Gemini interaction ID inside [ProviderOrigin.raw]. */
const val GEMINI_INTERACTION_ID_KEY = "interaction_id"

/**
 * The Gemini Interactions API behind the provider-neutral contract. The server keeps the
 * conversation, so a request carries the last Gemini interaction ID and only the newest item.
 */
class GeminiChatProvider(
    private val configuration: ProviderConfiguration.Gemini,
    private val engine: GeminiProviderImpl,
) : LlmProvider {
    private val profile = configuration.profile
    private val apiKey = configuration.apiKey.reveal()

    override val providerType: LlmProviderName = LlmProviderName.GEMINI

    override val defaultModelName: String = profile.modelId ?: engine.defaultModelName

    override fun capabilitiesFor(model: String): ProviderCapabilities {
        val tools =
            if (profile.toolCalling.mode == ToolCallingMode.AUTO) {
                SUPPORTED
            } else {
                Support.Unsupported(
                    "Tool calling is turned off for this profile",
                )
            }
        return ProviderCapabilities(
            toolCalling = tools,
            multipleToolCalls = tools,
            parallelToolCalls = tools,
            streaming = Support.Unsupported("Streaming is not implemented for the Gemini Interactions API"),
            reasoningEffort = Support.Unsupported("Not sent to the Gemini Interactions API"),
            modelDiscovery = SUPPORTED,
            outputLimit = Support.Unsupported("Not sent to the Gemini Interactions API"),
            imagesInToolResults =
                if (GeminiProviderImpl.PRE_GEMINI_3_MODEL_NAME.containsMatchIn(model)) {
                    Support.Unsupported("Gemini 1 and 2 models don't accept images in function results")
                } else {
                    Support.Supported(GeminiProviderImpl.SUPPORTED_IMAGE_MIME_TYPES)
                },
            toolNaming = ToolNamingPolicy.GEMINI,
            strictToolSchemas = Support.Unsupported("Gemini function declarations have no strict mode"),
            generationParameters = setOf(GenerationParameter.SERVICE_TIER),
            contextWindowTokens = profile.contextWindowHint,
        )
    }

    override fun toolDeclarationSize(
        declaration: ToolDeclaration,
        strict: Boolean,
    ): Int = engine.toolDeclarationSize(declaration)

    override suspend fun chat(request: LlmRequest): LlmResponse {
        val restricted = request.options.restrictTo(capabilitiesFor(request.model))
        restricted.dropped.forEach { Log.w(TAG, "Not sending ${it.parameter}: ${it.reason}") }

        val toolsAllowed = capabilitiesFor(request.model).toolCalling.isSupported
        val fixedChars =
            ContextBudget.weightedLength(request.systemInstruction) +
                if (toolsAllowed) request.toolSet.registry.declarations.sumOf { toolDeclarationSize(it, strict = false) } else 0
        val input =
            try {
                buildInput(request.conversation, fixedChars, request.maxContextChars)
            } catch (e: ContextTooLargeException) {
                return LlmResponse.Failure(e.error)
            } ?: return LlmResponse.Failure(LlmError.InvalidRequest("The conversation has no new input to send"))

        val response =
            engine.generateResponse(
                previousInteractionId = input.previousInteractionId,
                input = input.input,
                toolSet = if (toolsAllowed) request.toolSet else ToolSet.NONE,
                apiKey = apiKey,
                modelName = request.model,
                serviceTier = restricted.options.serviceTier ?: ServiceTier.STANDARD,
                systemInstruction = request.systemInstruction,
                timeouts = profile.timeouts,
            )
        return when (response) {
            is GeminiInteractionResult.Error ->
                LlmResponse.Failure(
                    response.error ?: LlmError.MalformedResponse(response.errorMessage),
                    TransportInfo(response.httpStatus, attempts = 1),
                )
            is GeminiInteractionResult.Success -> response.toNeutral(request.model, request.toolSet.registry, restricted.dropped)
        }
    }

    override suspend fun testConnection(): ConnectionTestResult {
        val start = TimeSource.Monotonic.markNow()
        return when (val result = engine.discoverModels(apiKey, profile.timeouts)) {
            is ModelDiscoveryResult.Failure -> ConnectionTestResult.Failure(result.error)
            else -> ConnectionTestResult.Success(start.elapsedNow().inWholeMilliseconds)
        }
    }

    override suspend fun listModels(): ModelDiscoveryResult = engine.discoverModels(apiKey, profile.timeouts)

    private class AnchoredInput(
        val previousInteractionId: String?,
        val input: GeminiInput,
    )

    /**
     * The anchor is the newest assistant turn, and only when this profile produced it: a later turn
     * from another provider, or another Gemini profile whose key may belong to a different account,
     * isn't in the server's state for this key, so then the whole history is sent as text.
     */
    private fun buildInput(
        conversation: List<ConversationItem>,
        fixedChars: Int,
        maxContextChars: Int?,
    ): AnchoredInput? {
        val last = conversation.lastOrNull() ?: return null
        val earlier = conversation.dropLast(1)
        val anchorTurn = earlier.lastOrNull { it is ConversationItem.AssistantTurn } as? ConversationItem.AssistantTurn
        val anchorId =
            anchorTurn
                ?.origin
                ?.takeIf { it.isFrom(LlmProviderName.GEMINI, profile.id) }
                ?.raw
                ?.get(GEMINI_INTERACTION_ID_KEY)
                ?.let { it as? JsonPrimitive }
                ?.contentOrNull
        // The server never got answers to the newest turn's calls, and the docs only show a function result following a call.
        val anchorAwaitsResults = anchorTurn?.toolCalls?.isNotEmpty() == true
        return when {
            last is ConversationItem.UserMessage && anchorId != null && !anchorAwaitsResults ->
                AnchoredInput(anchorId, GeminiInput.UserMessage(last.text))
            last is ConversationItem.ToolResults && anchorId != null ->
                AnchoredInput(
                    anchorId,
                    GeminiInput.ToolResponse(
                        last.results.map { ToolOutput(it.functionId, it.callId, it.result, it.images, wireName = it.wireName) },
                    ),
                )
            last is ConversationItem.AssistantTurn -> null
            else -> {
                val fit = maxContextChars?.let { ContextBudget.fit(earlier + last, fixedChars, it) }
                if (fit is ContextBudget.Fit.TooLarge) throw ContextTooLargeException(tooLarge(fit))
                val kept = (fit as? ContextBudget.Fit.Fits)?.conversation ?: (earlier + last)
                val trimmed = (fit as? ContextBudget.Fit.Fits)?.omitted == true
                AnchoredInput(null, GeminiInput.UserMessage(renderAsText(kept.dropLast(1), kept.last(), trimmed)))
            }
        }
    }

    private class ContextTooLargeException(val error: LlmError) : Exception()

    private fun tooLarge(fit: ContextBudget.Fit.TooLarge) =
        LlmError.InvalidRequest(
            "The request is about ${fit.neededChars} characters, over the limit of ${fit.maxChars}, " +
                "even without the earlier conversation. Start a new thread, or raise the context limit.",
        )

    private fun renderAsText(
        earlier: List<ConversationItem>,
        last: ConversationItem,
        trimmed: Boolean,
    ): String {
        val history = earlier.mapNotNull { it.toTranscriptLine() }
        val newest = last.toTranscriptLine().orEmpty()
        if (history.isEmpty()) return (last as? ConversationItem.UserMessage)?.text ?: newest
        val lastText = (last as? ConversationItem.UserMessage)?.text ?: newest
        val note = if (trimmed) "(Earlier parts of this conversation were left out to fit the context limit.)\n" else ""
        return "Conversation so far:\n$note${history.joinToString("\n")}\n\nNew message:\n$lastText"
    }

    private fun ConversationItem.toTranscriptLine(): String? =
        when (this) {
            is ConversationItem.UserMessage -> "User: $text"
            is ConversationItem.AssistantTurn -> {
                val text = parts.filterIsInstance<AssistantPart.Text>().joinToString(" ") { it.text }
                val calls = toolCalls.joinToString { it.wireName }
                listOfNotNull(
                    text.takeIf { it.isNotBlank() }?.let { "Assistant: $it" },
                    calls.takeIf { it.isNotBlank() }?.let { "Assistant called: $it" },
                ).joinToString("\n").ifEmpty { null }
            }
            is ConversationItem.ToolResults -> results.joinToString("\n") { "Tool ${it.wireName} returned: ${it.result}" }
        }

    private fun GeminiInteractionResult.Success.toNeutral(
        model: String,
        registry: ToolRegistry,
        dropped: List<com.example.appfunctions.agent.llm.core.DroppedParameter>,
    ): LlmResponse.Success {
        val neutralParts =
            parts.mapNotNull { part ->
                when (part) {
                    is LlmResponsePart.Text -> AssistantPart.Text(part.text)
                    is LlmResponsePart.Thought -> AssistantPart.Reasoning(part.thought)
                    is LlmResponsePart.ToolCall ->
                        AssistantPart.ToolCall(
                            callId = part.callId,
                            wireName = registry.aliasFor(ToolRef(part.packageName, part.functionId)) ?: part.functionId,
                            rawArguments = part.arguments.toJsonElement().toString(),
                            packageName = part.packageName,
                            functionId = part.functionId,
                        )
                    is LlmResponsePart.UnknownToolCall ->
                        AssistantPart.ToolCall(callId = part.callId, wireName = part.name, rawArguments = "{}")
                    is LlmResponsePart.InvalidToolCallArguments ->
                        AssistantPart.ToolCall(callId = part.callId, wireName = part.name, rawArguments = INVALID_ARGUMENTS)
                }
            }
        return LlmResponse.Success(
            turn =
                ConversationItem.AssistantTurn(
                    parts = neutralParts,
                    origin = ProviderOrigin(LlmProviderName.GEMINI, model, interactionOrigin(interactionId), profile.id),
                ),
            finishReason = if (neutralParts.any { it is AssistantPart.ToolCall }) FinishReason.TOOL_CALLS else FinishReason.STOP,
            usage = usage,
            warnings = dropped,
            transport = TransportInfo(httpStatus, attempts = 1),
        )
    }

    private fun interactionOrigin(interactionId: String): JsonObject = buildJsonObject { put(GEMINI_INTERACTION_ID_KEY, interactionId) }

    private companion object {
        const val TAG = "GeminiChatProvider"

        // A JSON string, so the orchestrator answers the call with an invalid-arguments error.
        const val INVALID_ARGUMENTS = "\"<invalid>\""
    }
}
