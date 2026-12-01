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

import com.example.appfunctions.agent.data.db.entities.AgentRunEntity
import com.example.appfunctions.agent.data.db.entities.AgentTraceEventEntity
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticErrorCategory
import com.example.appfunctions.agent.domain.diagnostics.RunKind
import com.example.appfunctions.agent.domain.diagnostics.RunProvider
import com.example.appfunctions.agent.domain.diagnostics.RunStatus
import com.example.appfunctions.agent.domain.diagnostics.RunSummary
import com.example.appfunctions.agent.domain.diagnostics.TraceEvent
import com.example.appfunctions.agent.domain.diagnostics.TraceEventType
import com.example.appfunctions.agent.llm.security.Redactor

internal const val MAX_DETAIL_CHARS = 200
internal const val MAX_ID_CHARS = 200

internal fun AgentRunEntity.toSummary(): RunSummary =
    RunSummary(
        correlationId = correlationId,
        threadId = threadId,
        messageId = messageId,
        kind = enumOrNull<RunKind>(kind) ?: RunKind.CHAT,
        startedAtEpochMillis = startedAtEpochMillis,
        provider =
            providerType?.let {
                RunProvider(it, modelId, endpoint.orEmpty(), capabilities.split(',').filter(String::isNotBlank))
            },
        status = enumOrNull<RunStatus>(status) ?: RunStatus.INTERRUPTED,
        errorCategory = errorCategory?.let { enumOrNull<DiagnosticErrorCategory>(it) },
        iterations = iterations,
        toolCallCount = toolCallCount,
        totalDurationMillis = totalDurationMillis,
        activeDurationMillis = activeDurationMillis,
        promptTokens = promptTokens,
        completionTokens = completionTokens,
        totalTokens = totalTokens,
        eventsTruncated = eventsTruncated,
    )

internal fun AgentTraceEventEntity.toEvent(): TraceEvent =
    TraceEvent(
        type = enumOrNull<TraceEventType>(type) ?: TraceEventType.RUN_ENDED,
        elapsedMillis = elapsedMillis,
        durationMillis = durationMillis,
        functionId = functionId,
        callId = callId,
        httpStatus = httpStatus,
        attempts = attempts,
        count = count,
        promptTokens = promptTokens,
        completionTokens = completionTokens,
        totalTokens = totalTokens,
        status = status,
        reason = reason,
        errorCategory = errorCategory?.let { enumOrNull<DiagnosticErrorCategory>(it) },
        detail = detail,
    )

/** The stored form of [this]: identifiers are cut and free text is redacted and cut, so a row can't grow or leak. */
internal fun TraceEvent.toEntity(
    correlationId: String,
    seq: Int,
    elapsed: Long,
): AgentTraceEventEntity =
    AgentTraceEventEntity(
        correlationId = correlationId,
        seq = seq,
        type = type.name,
        elapsedMillis = elapsed,
        durationMillis = durationMillis,
        functionId = functionId?.take(MAX_ID_CHARS),
        callId = callId?.take(MAX_ID_CHARS),
        httpStatus = httpStatus,
        attempts = attempts,
        count = count,
        promptTokens = promptTokens,
        completionTokens = completionTokens,
        totalTokens = totalTokens,
        status = status?.take(MAX_ID_CHARS),
        reason = reason?.take(MAX_ID_CHARS),
        errorCategory = errorCategory?.name,
        detail = detail?.let { Redactor.Default.redactText(it).take(MAX_DETAIL_CHARS) },
    )

private inline fun <reified T : Enum<T>> enumOrNull(name: String): T? = enumValues<T>().firstOrNull { it.name == name }
