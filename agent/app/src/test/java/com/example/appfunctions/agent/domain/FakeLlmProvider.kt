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
package com.example.appfunctions.agent.domain

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.tools.ToolDeclaration
import com.example.appfunctions.agent.domain.tools.ToolNamingPolicy
import com.example.appfunctions.agent.llm.core.ConnectionTestResult
import com.example.appfunctions.agent.llm.core.GenerationParameter
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.core.LlmRequest
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.core.LlmStreamEvent
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.llm.core.OutputLimit
import com.example.appfunctions.agent.llm.core.ProviderCapabilities
import com.example.appfunctions.agent.llm.core.SUPPORTED
import com.example.appfunctions.agent.llm.core.Support
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Capabilities of a provider that supports everything the orchestrator may ask for. */
val FULL_TEST_CAPABILITIES =
    ProviderCapabilities(
        toolCalling = SUPPORTED,
        multipleToolCalls = SUPPORTED,
        parallelToolCalls = SUPPORTED,
        streaming = SUPPORTED,
        reasoningEffort = Support.Unsupported("test"),
        modelDiscovery = SUPPORTED,
        outputLimit = Support.Supported(OutputLimit("max_tokens")),
        imagesInToolResults = Support.Supported(setOf("image/png")),
        toolNaming = ToolNamingPolicy.GEMINI,
        strictToolSchemas = Support.Unsupported("test"),
        generationParameters = GenerationParameter.entries.toSet(),
    )

/** What every tool declaration counts for against a budget when a test uses [FakeLlmProvider]. */
const val FAKE_TOOL_SIZE = 100

class FakeLlmProvider : LlmProvider {
    override val providerType: LlmProviderName = LlmProviderName.GEMINI
    override var defaultModelName: String? = null

    override fun toolDeclarationSize(
        declaration: ToolDeclaration,
        strict: Boolean,
    ): Int = FAKE_TOOL_SIZE

    var capabilities: ProviderCapabilities = FULL_TEST_CAPABILITIES
    var responseToReturn: LlmResponse = LlmResponse.Failure(LlmError.MalformedResponse("Default fake error"))
    private val enqueuedResponses = mutableListOf<LlmResponse>()
    var connectionResult: ConnectionTestResult = ConnectionTestResult.Success(0)
    var modelsResult: ModelDiscoveryResult = ModelDiscoveryResult.Success(emptyList())
    var listModelsCalls = 0
    val requests = mutableListOf<LlmRequest>()
    val streamRequests = mutableListOf<LlmRequest>()

    fun enqueueResponse(response: LlmResponse) {
        enqueuedResponses.add(response)
    }

    override fun capabilitiesFor(model: String): ProviderCapabilities = capabilities

    override suspend fun chat(request: LlmRequest): LlmResponse {
        requests += request
        return if (enqueuedResponses.isNotEmpty()) enqueuedResponses.removeAt(0) else responseToReturn
    }

    override fun stream(request: LlmRequest): Flow<LlmStreamEvent> =
        flow {
            streamRequests += request
            when (val response = if (enqueuedResponses.isNotEmpty()) enqueuedResponses.removeAt(0) else responseToReturn) {
                is LlmResponse.Success -> emit(LlmStreamEvent.Completed(response))
                is LlmResponse.Failure -> emit(LlmStreamEvent.Failed(response.error))
            }
        }

    override suspend fun testConnection(): ConnectionTestResult = connectionResult

    override suspend fun listModels(): ModelDiscoveryResult {
        listModelsCalls++
        return modelsResult
    }
}
