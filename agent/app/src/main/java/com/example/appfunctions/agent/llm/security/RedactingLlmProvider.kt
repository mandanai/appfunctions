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
package com.example.appfunctions.agent.llm.security

import com.example.appfunctions.agent.llm.core.ConnectionTestResult
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.core.LlmRequest
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.core.LlmStreamEvent
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.llm.core.ModelProbeResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Masks credentials in every [LlmError] [delegate] reports, so no caller ever sees a raw server message. */
class RedactingLlmProvider(
    val delegate: LlmProvider,
    private val redactor: Redactor,
) : LlmProvider by delegate {
    override suspend fun chat(request: LlmRequest): LlmResponse = delegate.chat(request).redacted()

    override fun stream(request: LlmRequest): Flow<LlmStreamEvent> =
        delegate.stream(request).map { event ->
            if (event is LlmStreamEvent.Failed) LlmStreamEvent.Failed(event.error.redacted(redactor)) else event
        }

    override suspend fun testConnection(): ConnectionTestResult =
        when (val result = delegate.testConnection()) {
            is ConnectionTestResult.Failure -> ConnectionTestResult.Failure(result.error.redacted(redactor))
            is ConnectionTestResult.Success -> result
        }

    override suspend fun listModels(): ModelDiscoveryResult = delegate.listModels().redacted()

    override suspend fun probeModels(): ModelProbeResult =
        when (val result = delegate.probeModels()) {
            is ModelProbeResult.Failure -> ModelProbeResult.Failure(result.error.redacted(redactor))
            else -> result
        }

    override suspend fun probe(request: LlmRequest): LlmResponse = delegate.probe(request).redacted()

    private fun LlmResponse.redacted(): LlmResponse =
        if (this is LlmResponse.Failure) LlmResponse.Failure(error.redacted(redactor)) else this

    private fun ModelDiscoveryResult.redacted(): ModelDiscoveryResult =
        when (this) {
            is ModelDiscoveryResult.Failure -> ModelDiscoveryResult.Failure(error.redacted(redactor))
            is ModelDiscoveryResult.Unsupported -> ModelDiscoveryResult.Unsupported(redactor.redactText(reason))
            is ModelDiscoveryResult.Success -> this
        }
}

fun LlmError.redacted(redactor: Redactor): LlmError =
    when (this) {
        is LlmError.Authentication -> copy(message = redactor.redactText(message))
        is LlmError.RateLimited -> copy(message = redactor.redactText(message))
        is LlmError.InvalidRequest -> copy(message = redactor.redactText(message))
        is LlmError.Server -> copy(message = redactor.redactText(message))
        is LlmError.Network -> copy(message = redactor.redactText(message))
        is LlmError.NotConfigured -> copy(message = redactor.redactText(message))
        is LlmError.MalformedResponse -> copy(message = redactor.redactText(message))
        is LlmError.Unsupported -> this
    }
