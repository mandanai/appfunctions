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
package com.example.appfunctions.agent.llm.core

import com.example.appfunctions.agent.data.LlmModel
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.tools.ToolDeclaration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * A chat provider bound to one configuration (endpoint and credentials). Implementations rethrow
 * `CancellationException` and report every other failure as an [LlmError].
 */
interface LlmProvider {
    val providerType: LlmProviderName

    /** The model new threads use while [listModels] returns it, or null for no preference. */
    val defaultModelName: String?
        get() = null

    fun capabilitiesFor(model: String): ProviderCapabilities

    /** The characters [declaration] takes up in a request to this provider, in its strict form if [strict]. */
    fun toolDeclarationSize(
        declaration: ToolDeclaration,
        strict: Boolean = false,
    ): Int

    suspend fun chat(request: LlmRequest): LlmResponse

    fun stream(request: LlmRequest): Flow<LlmStreamEvent> = flowOf(LlmStreamEvent.Failed(LlmError.Unsupported("streaming")))

    suspend fun testConnection(): ConnectionTestResult

    suspend fun listModels(): ModelDiscoveryResult

    /**
     * What the server itself lists, for diagnostics: unlike [listModels] it adds no model the profile
     * names, so it can say whether the chosen model is really offered.
     */
    suspend fun probeModels(): ModelProbeResult =
        when (val result = listModels()) {
            is ModelDiscoveryResult.Success -> ModelProbeResult.Listed(result.models.map { it.id })
            is ModelDiscoveryResult.Unsupported -> ModelProbeResult.NotListed
            is ModelDiscoveryResult.Failure -> ModelProbeResult.Failure(result.error)
        }

    /**
     * One request for diagnostics: like [chat] but never retried, so a failing paid call costs one
     * request and its latency is the server's, without backoff.
     */
    suspend fun probe(request: LlmRequest): LlmResponse = chat(request)
}

/**
 * Returns the model for new threads among [availableModels]: the one named
 * [LlmProvider.defaultModelName] if listed, otherwise the first, or null if there are none.
 */
fun LlmProvider.resolveDefaultModel(availableModels: List<LlmModel>): LlmModel? =
    availableModels.find { it.modelName == defaultModelName } ?: availableModels.firstOrNull()
