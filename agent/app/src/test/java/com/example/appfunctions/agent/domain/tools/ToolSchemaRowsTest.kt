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
package com.example.appfunctions.agent.domain.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSchemaRowsTest {
    private val address =
        ToolSchema.Obj(
            properties =
                linkedMapOf(
                    "street" to ToolSchema.Str(description = "Street"),
                    "zip" to ToolSchema.Integer(bits = 64),
                ),
            required = listOf("street"),
            description = "Where",
        )

    private val input =
        ToolSchema.Obj(
            properties =
                linkedMapOf(
                    "text" to ToolSchema.Str(enumValues = listOf("a", "b"), description = "Text"),
                    "to" to ToolSchema.Arr(ToolSchema.Str(isFileReference = true), description = "Recipients"),
                    "where" to address,
                    "ratio" to ToolSchema.Num(bits = 32, nullable = true),
                    "flag" to ToolSchema.Bool(),
                ),
            required = listOf("text", "where"),
        )

    @Test
    fun parametersAreListedInDeclaredOrderWithTheirNestedFields() {
        val rows = input.parameterRows()

        assertEquals(listOf("text", "to", null, "where", "street", "zip", "ratio", "flag"), rows.map { it.name })
        assertEquals(listOf(0, 0, 1, 0, 1, 1, 0, 0), rows.map { it.depth })
    }

    @Test
    fun requiredAndNullableAreCarriedPerRow() {
        val rows = input.parameterRows().associateBy { it.name }

        assertTrue(rows.getValue("text").required)
        assertTrue(!rows.getValue("to").required)
        assertTrue(rows.getValue("street").required)
        assertTrue(!rows.getValue("zip").required)
        assertTrue(rows.getValue("ratio").nullable)
    }

    @Test
    fun typesWidthsEnumsAndFileReferencesAreKept() {
        val rows = input.parameterRows()

        assertEquals(SchemaType.STRING, rows[0].type)
        assertEquals(listOf("a", "b"), rows[0].enumValues)
        assertEquals(SchemaType.ARRAY, rows[1].type)
        assertEquals(SchemaType.STRING, rows[2].type)
        assertTrue(rows[2].isFileReference)
        assertEquals(64, rows.first { it.name == "zip" }.bits)
        assertEquals(32, rows.first { it.name == "ratio" }.bits)
    }

    @Test
    fun noParametersMeansNoRows() {
        assertEquals(emptyList<SchemaRow>(), ToolSchema.Obj(emptyMap(), emptyList()).parameterRows())
    }
}
