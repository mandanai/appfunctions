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

import androidx.appfunctions.metadata.AppFunctionArrayTypeMetadata
import androidx.appfunctions.metadata.AppFunctionBooleanTypeMetadata
import androidx.appfunctions.metadata.AppFunctionComponentsMetadata
import androidx.appfunctions.metadata.AppFunctionDataTypeMetadata
import androidx.appfunctions.metadata.AppFunctionDoubleTypeMetadata
import androidx.appfunctions.metadata.AppFunctionIntTypeMetadata
import androidx.appfunctions.metadata.AppFunctionLongTypeMetadata
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionObjectTypeMetadata
import androidx.appfunctions.metadata.AppFunctionParameterMetadata
import androidx.appfunctions.metadata.AppFunctionReferenceTypeMetadata
import androidx.appfunctions.metadata.AppFunctionResponseMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import com.example.appfunctions.agent.llm.gemini.GeminiToolConverter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiToolConverterTest {
    private val converter = OpenAiToolConverter(GeminiToolConverter())

    private fun param(
        name: String,
        type: AppFunctionDataTypeMetadata,
        required: Boolean = true,
    ) = AppFunctionParameterMetadata(name = name, isRequired = required, dataType = type, description = "the $name")

    private fun tool(
        vararg parameters: AppFunctionParameterMetadata,
        components: AppFunctionComponentsMetadata = AppFunctionComponentsMetadata(emptyMap()),
    ) = AppFunctionMetadata(
        id = "com.example.notes.NoteFunctions#create",
        packageName = "com.example.notes",
        isEnabled = true,
        schema = null,
        parameters = parameters.toList(),
        response = AppFunctionResponseMetadata(valueType = AppFunctionStringTypeMetadata(isNullable = false), description = ""),
        components = components,
        description = "Creates a note.",
        deprecation = null,
    )

    private fun function(tool: AppFunctionMetadata): JsonObject = converter.convert(tool)["function"]!!.jsonObject

    private fun properties(function: JsonObject): JsonObject = function["parameters"]!!.jsonObject["properties"]!!.jsonObject

    private val schemaKeywords = setOf("type", "properties", "required", "items", "enum", "description", "format")

    /** Every schema object reachable below [element], skipping the user-chosen names of `properties`. */
    private fun schemas(element: JsonElement): List<JsonObject> =
        when (element) {
            is JsonObject ->
                listOf(element) +
                    element.flatMap { (key, value) ->
                        when {
                            key == "properties" -> (value as JsonObject).values.flatMap(::schemas)
                            key == "enum" || key == "required" -> emptyList()
                            else -> schemas(value)
                        }
                    }
            is JsonArray -> element.flatMap(::schemas)
            else -> emptyList()
        }

    @Test
    fun `a tool is a function declaration with a valid name and its description`() {
        val converted = converter.convert(tool(param("title", AppFunctionStringTypeMetadata(isNullable = false))))

        assertEquals("function", converted["type"]!!.jsonPrimitive.content)
        val function = converted["function"]!!.jsonObject
        assertEquals("Creates a note.", function["description"]!!.jsonPrimitive.content)
        assertTrue(function["name"]!!.jsonPrimitive.content.matches(Regex("[a-zA-Z0-9_-]{1,64}")))
        assertFalse("strict" in function)
    }

    @Test
    fun `every data type becomes plain JSON Schema`() {
        val address =
            AppFunctionObjectTypeMetadata(
                properties =
                    mapOf(
                        "street" to AppFunctionStringTypeMetadata(isNullable = false),
                        "zip" to AppFunctionIntTypeMetadata(isNullable = true),
                    ),
                required = listOf("street"),
                qualifiedName = "com.example.Address",
                isNullable = false,
            )
        val components = AppFunctionComponentsMetadata(mapOf("com.example.Address" to address))
        val converted =
            function(
                tool(
                    param("kind", AppFunctionStringTypeMetadata(isNullable = false, enumValues = setOf("a", "b"))),
                    param("level", AppFunctionIntTypeMetadata(isNullable = false, enumValues = setOf(1, 2))),
                    param("count", AppFunctionLongTypeMetadata(isNullable = false)),
                    param("ratio", AppFunctionDoubleTypeMetadata(isNullable = false)),
                    param("flag", AppFunctionBooleanTypeMetadata(isNullable = false), required = false),
                    param(
                        "tags",
                        AppFunctionArrayTypeMetadata(itemType = AppFunctionStringTypeMetadata(isNullable = false), isNullable = false),
                    ),
                    param("home", AppFunctionReferenceTypeMetadata(referenceDataType = "com.example.Address", isNullable = false)),
                    param("photoUri", AppFunctionStringTypeMetadata(isNullable = false)),
                    components = components,
                ),
            )

        val properties = properties(converted)
        assertEquals(listOf("a", "b"), properties["kind"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("1", "2"), properties["level"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("integer", properties["count"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("number", properties["ratio"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("array", properties["tags"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("string", properties["tags"]!!.jsonObject["items"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val home = properties["home"]!!.jsonObject
        assertEquals("object", home["type"]!!.jsonPrimitive.content)
        assertEquals(setOf("street", "zip"), home["properties"]!!.jsonObject.keys)
        assertEquals(listOf("street"), home["required"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertFalse("format" in properties["photoUri"]!!.jsonObject)
        assertTrue("flag" !in converted["parameters"]!!.jsonObject["required"]!!.jsonArray.map { it.jsonPrimitive.content })

        schemas(converted["parameters"]!!).forEach { schema ->
            assertTrue("Not JSON Schema: ${schema.keys - schemaKeywords}", schema.keys.all { it in schemaKeywords })
        }
    }

    @Test
    fun `a parameter named like a Gemini schema key keeps its name`() {
        val converted =
            function(
                tool(
                    param("enums", AppFunctionStringTypeMetadata(isNullable = false, enumValues = setOf("x"))),
                    param("format", AppFunctionStringTypeMetadata(isNullable = false)),
                ),
            )

        val properties = properties(converted)
        assertEquals(setOf("enums", "format"), properties.keys)
        assertEquals(listOf("x"), properties["enums"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("string", properties["format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }
}
