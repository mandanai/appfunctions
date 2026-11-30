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

import com.example.appfunctions.agent.domain.tools.ToolDeclaration
import com.example.appfunctions.agent.domain.tools.ToolDeclarationRenderer
import com.example.appfunctions.agent.domain.tools.ToolSchema
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Renders Chat Completions `tools` entries as plain JSON Schema. With `strict`, every object is
 * closed and fully required, and the parameters that were optional become nullable, as Structured
 * Outputs demands.
 */
@Singleton
class OpenAiToolRenderer
    @Inject
    constructor() : ToolDeclarationRenderer<JsonObject> {
        override fun render(
            declaration: ToolDeclaration,
            strict: Boolean,
        ): JsonObject =
            buildJsonObject {
                put("type", JsonPrimitive("function"))
                put(
                    "function",
                    buildJsonObject {
                        put("name", JsonPrimitive(declaration.alias))
                        put("description", JsonPrimitive(declaration.description))
                        put("parameters", objectBody(declaration.input, strict, describeAllProperties = true))
                        if (strict) put("strict", JsonPrimitive(true))
                    },
                )
            }

        private fun objectBody(
            schema: ToolSchema.Obj,
            strict: Boolean,
            describeAllProperties: Boolean,
        ): JsonObject =
            buildJsonObject {
                put("type", JsonPrimitive("object"))
                put(
                    "properties",
                    buildJsonObject {
                        schema.properties.forEach { (name, property) ->
                            val optionalInStrict = strict && name !in schema.required
                            put(name, node(property, strict, describeAllProperties, nullable = property.nullable || optionalInStrict))
                        }
                    },
                )
                val required = if (strict) schema.properties.keys.toList() else schema.required
                if (required.isNotEmpty() || strict) {
                    put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
                }
                if (strict) put("additionalProperties", JsonPrimitive(false))
            }

        private fun node(
            schema: ToolSchema,
            strict: Boolean,
            describeAlways: Boolean,
            nullable: Boolean,
        ): JsonObject =
            buildJsonObject {
                when (schema) {
                    is ToolSchema.Obj -> {
                        val body = objectBody(schema, strict, describeAllProperties = false)
                        put("type", typeOf("object", nullable))
                        body.forEach { (key, value) -> if (key != "type") put(key, value) }
                    }
                    is ToolSchema.Arr -> {
                        put("type", typeOf("array", nullable))
                        put("items", node(schema.items, strict, describeAlways = false, nullable = schema.items.nullable))
                    }
                    is ToolSchema.Str -> {
                        put("type", typeOf("string", nullable))
                        schema.enumValues?.takeIf { it.isNotEmpty() }?.let { values ->
                            put("enum", enumArray(values.map { JsonPrimitive(it) }, nullable))
                        }
                    }
                    is ToolSchema.Integer -> {
                        put("type", typeOf("integer", nullable))
                        schema.enumValues?.takeIf { it.isNotEmpty() }?.let { values ->
                            put("enum", enumArray(values.map { JsonPrimitive(it) }, nullable))
                        }
                    }
                    is ToolSchema.Num -> put("type", typeOf("number", nullable))
                    is ToolSchema.Bool -> put("type", typeOf("boolean", nullable))
                }
                if (describeAlways || schema.description.isNotBlank()) {
                    put("description", JsonPrimitive(schema.description))
                }
            }

        private fun typeOf(
            name: String,
            nullable: Boolean,
        ): JsonElement = if (nullable) JsonArray(listOf(JsonPrimitive(name), JsonPrimitive("null"))) else JsonPrimitive(name)

        private fun enumArray(
            values: List<JsonPrimitive>,
            nullable: Boolean,
        ): JsonArray = JsonArray(if (nullable) values + JsonNull else values)
    }
