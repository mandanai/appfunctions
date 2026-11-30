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

import androidx.appfunctions.metadata.AppFunctionMetadata
import com.example.appfunctions.agent.domain.appfunction.ToolConverter
import com.example.appfunctions.agent.llm.gemini.GeminiToolConverter
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Chat Completions `tools` entries, built on the schemas [GeminiToolConverter] produces with the
 * Gemini-only fields normalized to plain JSON Schema. Tools are not marked `strict`.
 */
@Singleton
class OpenAiToolConverter
    @Inject
    constructor(
        private val geminiToolConverter: GeminiToolConverter,
    ) : ToolConverter<JsonObject> {
        override fun convert(tool: AppFunctionMetadata): JsonObject {
            val schema = normalize(geminiToolConverter.convert(tool)).jsonObject
            return buildJsonObject {
                put("type", JsonPrimitive("function"))
                put(
                    "function",
                    buildJsonObject {
                        put("name", JsonPrimitive(getToolName(tool)))
                        schema["description"]?.let { put("description", it) }
                        schema["parameters"]?.let { put("parameters", it) }
                    },
                )
            }
        }

        override fun getToolName(tool: AppFunctionMetadata): String = geminiToolConverter.getFunctionName(tool, MAX_NAME_LENGTH)

        private fun normalize(element: JsonElement): JsonElement = if (element is JsonObject) normalizeSchema(element) else element

        /** Rewrites a schema object; the keys of a `properties` map are parameter names and stay as they are. */
        private fun normalizeSchema(schema: JsonObject): JsonObject =
            buildJsonObject {
                for ((key, value) in schema) {
                    when {
                        key == "format" && (value as? JsonPrimitive)?.content == "file_reference" -> Unit
                        key == "enums" -> put("enum", value)
                        key == "properties" && value is JsonObject ->
                            put(
                                key,
                                JsonObject(
                                    value.mapValues {
                                            (_, property) ->
                                        normalize(property)
                                    },
                                ),
                            )
                        else -> put(key, normalize(value))
                    }
                }
            }

        companion object {
            /** OpenAI function names allow `a-zA-Z0-9_-` and at most 64 characters. */
            const val MAX_NAME_LENGTH = 64
        }
    }
