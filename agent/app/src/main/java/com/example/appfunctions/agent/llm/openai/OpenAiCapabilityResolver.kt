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

import com.example.appfunctions.agent.domain.tools.ToolNamingPolicy
import com.example.appfunctions.agent.llm.core.GenerationParameter
import com.example.appfunctions.agent.llm.core.OutputLimit
import com.example.appfunctions.agent.llm.core.ProviderCapabilities
import com.example.appfunctions.agent.llm.core.ReasoningEffort
import com.example.appfunctions.agent.llm.core.SUPPORTED
import com.example.appfunctions.agent.llm.core.Support

/**
 * What an OpenAI-compatible endpoint takes, per model. OpenAI's own models are classified by
 * family; any other endpoint is unknown, so only parameters the caller explicitly set are sent and
 * the output limit uses the older `max_tokens` name that compatible servers share.
 *
 * A profile may override the output limit's wire name ([tokenLimitWireName]), turn tool calling off,
 * and state a context window.
 */
internal class OpenAiCapabilityResolver(
    private val isOpenAiHost: Boolean,
    private val tokenLimitWireName: String? = null,
    private val toolCallingEnabled: Boolean = true,
    private val strictSchemasEnabled: Boolean = false,
    private val contextWindowTokens: Int? = null,
) {
    fun resolve(model: String): ProviderCapabilities {
        val reasoning = isOpenAiHost && REASONING_MODEL.containsMatchIn(model)
        val parameters =
            buildSet {
                if (!reasoning) {
                    add(GenerationParameter.TEMPERATURE)
                    add(GenerationParameter.TOP_P)
                    add(GenerationParameter.PARALLEL_TOOL_CALLS)
                }
                if (isOpenAiHost) add(GenerationParameter.STREAM_USAGE)
            }
        return ProviderCapabilities(
            toolCalling = toolSupport(),
            multipleToolCalls = toolSupport(),
            parallelToolCalls = toolSupport(),
            streaming = SUPPORTED,
            reasoningEffort =
                if (isOpenAiHost && !reasoning) {
                    Support.Unsupported("${model.ifBlank { "This model" }} is not a reasoning model")
                } else {
                    Support.Supported(COMMON_EFFORTS)
                },
            modelDiscovery = SUPPORTED,
            outputLimit =
                Support.Supported(OutputLimit(tokenLimitWireName ?: if (isOpenAiHost) "max_completion_tokens" else "max_tokens")),
            imagesInToolResults = Support.Unsupported("Chat Completions tool messages accept text only"),
            toolNaming = ToolNamingPolicy.OPENAI_COMPATIBLE,
            strictToolSchemas =
                if (strictSchemasEnabled) SUPPORTED else Support.Unsupported("Strict tool schemas are not turned on for this profile"),
            generationParameters = parameters,
            contextWindowTokens = contextWindowTokens,
        )
    }

    private fun toolSupport(): Support<Unit> =
        if (toolCallingEnabled) SUPPORTED else Support.Unsupported("Tool calling is turned off for this profile")

    companion object {
        /**
         * Whether OpenAI's `/models` entry [id] is a text chat model. The docs don't list endpoint support per
         * model, so this is a name heuristic: it drops the media, realtime, embedding and legacy families.
         */
        fun isChatModelId(id: String): Boolean = CHAT_MODEL.containsMatchIn(id) && !NON_CHAT_PART.containsMatchIn(id)

        private val CHAT_MODEL = Regex("^(gpt-|o\\d|chatgpt-)")
        private val NON_CHAT_PART =
            Regex("image|realtime|live|transcribe|whisper|tts|audio|embedding|moderation|dall-e|instruct|search|codex")

        private val REASONING_MODEL = Regex("^(o\\d|gpt-5|gpt-6)")

        /** The effort values every documented reasoning model accepts; the rest vary by model. */
        private val COMMON_EFFORTS = setOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH)
    }
}
