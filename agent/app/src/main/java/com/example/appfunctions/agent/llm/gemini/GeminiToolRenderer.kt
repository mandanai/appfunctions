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

import com.example.appfunctions.agent.domain.tools.ToolDeclaration
import com.example.appfunctions.agent.domain.tools.ToolDeclarationRenderer
import com.example.appfunctions.agent.domain.tools.ToolSchema
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Renders Gemini Interactions function declarations. Nullability and string patterns are not sent:
 * the Interactions schema dialect for them is unconfirmed, so a nullable parameter is declared like
 * an optional one.
 */
@Singleton
class GeminiToolRenderer
    @Inject
    constructor() : ToolDeclarationRenderer<JsonObject> {
        override fun render(
            declaration: ToolDeclaration,
            strict: Boolean,
        ): JsonObject =
            buildJsonObject {
                put(KEY_NAME, JsonPrimitive(declaration.alias))
                put(KEY_DESCRIPTION, JsonPrimitive(declaration.description))
                put(KEY_PARAMETERS, objectBody(declaration.input, describeAllProperties = true))
            }

        private fun objectBody(
            schema: ToolSchema.Obj,
            describeAllProperties: Boolean,
        ): JsonObject =
            buildJsonObject {
                put(KEY_TYPE, JsonPrimitive(VALUE_OBJECT))
                put(
                    KEY_PROPERTIES,
                    buildJsonObject {
                        schema.properties.forEach { (name, property) -> put(name, node(property, describeAlways = describeAllProperties)) }
                    },
                )
                if (schema.required.isNotEmpty()) {
                    put(KEY_REQUIRED, buildJsonArray { schema.required.forEach { add(JsonPrimitive(it)) } })
                }
            }

        /** A property's description is always sent at the top level and only when there is one below it. */
        private fun node(
            schema: ToolSchema,
            describeAlways: Boolean,
        ): JsonObject =
            buildJsonObject {
                when (schema) {
                    is ToolSchema.Obj -> objectBody(schema, describeAllProperties = false).forEach { (key, value) -> put(key, value) }
                    is ToolSchema.Arr -> {
                        put(KEY_TYPE, JsonPrimitive(VALUE_ARRAY))
                        put(KEY_ITEMS, node(schema.items, describeAlways = false))
                    }
                    is ToolSchema.Str -> {
                        put(KEY_TYPE, JsonPrimitive(VALUE_STRING))
                        if (schema.isFileReference) put(KEY_FORMAT, JsonPrimitive(VALUE_FILE_REFERENCE))
                        schema.enumValues?.takeIf { it.isNotEmpty() }?.let { values ->
                            put(KEY_ENUMS, buildJsonArray { values.forEach { add(JsonPrimitive(it)) } })
                        }
                    }
                    is ToolSchema.Integer -> {
                        put(KEY_TYPE, JsonPrimitive(VALUE_INTEGER))
                        schema.enumValues?.takeIf { it.isNotEmpty() }?.let { values ->
                            put(KEY_ENUMS, buildJsonArray { values.forEach { add(JsonPrimitive(it)) } })
                        }
                    }
                    is ToolSchema.Num -> put(KEY_TYPE, JsonPrimitive(VALUE_NUMBER))
                    is ToolSchema.Bool -> put(KEY_TYPE, JsonPrimitive(VALUE_BOOLEAN))
                }
                if (describeAlways || schema.description.isNotBlank()) {
                    put(KEY_DESCRIPTION, JsonPrimitive(schema.description))
                }
            }

        private companion object {
            const val KEY_NAME = "name"
            const val KEY_DESCRIPTION = "description"
            const val KEY_PARAMETERS = "parameters"
            const val KEY_TYPE = "type"
            const val KEY_FORMAT = "format"
            const val KEY_PROPERTIES = "properties"
            const val KEY_REQUIRED = "required"
            const val KEY_ITEMS = "items"
            const val KEY_ENUMS = "enums"
            const val VALUE_FILE_REFERENCE = "file_reference"
            const val VALUE_OBJECT = "object"
            const val VALUE_STRING = "string"
            const val VALUE_INTEGER = "integer"
            const val VALUE_BOOLEAN = "boolean"
            const val VALUE_NUMBER = "number"
            const val VALUE_ARRAY = "array"
        }
    }
