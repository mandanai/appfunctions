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
package com.example.appfunctions.agent.domain.diagnostics

import com.example.appfunctions.agent.llm.security.Redactor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject

/**
 * Builds the JSON a developer can copy or save. It holds what a run recorded and nothing else: no
 * conversation, thread or message identifiers, and never a payload. Every string is redacted once more.
 */
class ExportDiagnosticsUseCase
    @Inject
    constructor(
        private val repository: DiagnosticsRepository,
        private val clock: DiagnosticsClock,
        private val environment: DiagnosticsEnvironment,
    ) {
        /** The export of every stored run, or of the run [correlationId] only. */
        suspend operator fun invoke(correlationId: String? = null): String {
            val runs = repository.allRuns().filter { correlationId == null || it.summary.correlationId == correlationId }
            return JSON.encodeToString(JsonObject.serializer(), document(runs))
        }

        private fun document(runs: List<DiagnosticRun>) =
            buildJsonObject {
                put("schemaVersion", SCHEMA_VERSION)
                put("generatedAtEpochMillis", clock.nowEpochMillis())
                put(
                    "app",
                    buildJsonObject {
                        putText("versionName", environment.appVersion)
                        putText("buildType", environment.buildType)
                        put("sdkInt", environment.sdkInt)
                    },
                )
                put("runs", JsonArray(runs.map(::runJson)))
            }

        private fun runJson(run: DiagnosticRun): JsonObject =
            buildJsonObject {
                val summary = run.summary
                putText("correlationId", summary.correlationId)
                putText("kind", summary.kind.name)
                put("startedAtEpochMillis", summary.startedAtEpochMillis)
                summary.provider?.let { provider ->
                    put(
                        "provider",
                        buildJsonObject {
                            putText("type", provider.providerType)
                            putText("modelId", provider.modelId)
                            putText("endpoint", provider.endpoint)
                            put("capabilities", buildJsonArray { provider.capabilities.forEach { add(JsonPrimitive(it)) } })
                        },
                    )
                }
                putText("status", summary.status.name)
                putText("errorCategory", summary.errorCategory?.name)
                put("iterations", summary.iterations)
                put("toolCallCount", summary.toolCallCount)
                put("totalDurationMillis", summary.totalDurationMillis)
                put("activeDurationMillis", summary.activeDurationMillis)
                put(
                    "tokens",
                    buildJsonObject {
                        put("prompt", summary.promptTokens)
                        put("completion", summary.completionTokens)
                        put("total", summary.totalTokens)
                    },
                )
                put("eventsTruncated", summary.eventsTruncated)
                put("events", JsonArray(run.events.map(::eventJson)))
            }

        private fun eventJson(event: TraceEvent): JsonObject =
            buildJsonObject {
                putText("type", event.type.name)
                put("elapsedMillis", event.elapsedMillis)
                event.durationMillis?.let { put("durationMillis", it) }
                putText("functionId", event.functionId)
                putText("callId", event.callId)
                event.httpStatus?.let { put("httpStatus", it) }
                event.attempts?.let { put("attempts", it) }
                event.count?.let { put("count", it) }
                event.promptTokens?.let { put("promptTokens", it) }
                event.completionTokens?.let { put("completionTokens", it) }
                event.totalTokens?.let { put("totalTokens", it) }
                putText("status", event.status)
                putText("reason", event.reason)
                putText("errorCategory", event.errorCategory?.name)
                putText("detail", event.detail)
            }

        private fun JsonObjectBuilder.putText(
            key: String,
            value: String?,
        ) {
            if (value != null) put(key, Redactor.Default.redactText(value))
        }

        private companion object {
            const val SCHEMA_VERSION = 1
            val JSON = Json { prettyPrint = true }
        }
    }
