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

class StrictSchemaCheckTest {
    private fun obj(
        vararg properties: Pair<String, ToolSchema>,
        required: List<String> = properties.map { it.first },
    ) = ToolSchema.Obj(properties.toMap(), required)

    private fun violations(input: ToolSchema.Obj): List<ToolWarning> = (StrictSchemaCheck.check(input) as StrictCheck.Ineligible).violations

    private fun nested(levels: Int): ToolSchema.Obj {
        var schema = obj("leaf" to ToolSchema.Str())
        repeat(levels - 1) { schema = obj("child" to schema) }
        return schema
    }

    @Test
    fun plainSchema_isEligible() {
        val input = obj("a" to ToolSchema.Str(), "b" to ToolSchema.Arr(ToolSchema.Integer()), required = listOf("a"))

        assertEquals(StrictCheck.Eligible, StrictSchemaCheck.check(input))
    }

    @Test
    fun noParameters_isEligible() {
        assertEquals(StrictCheck.Eligible, StrictSchemaCheck.check(ToolSchema.Obj(emptyMap(), emptyList())))
    }

    @Test
    fun optionalNullable_isEligible() {
        val input = obj("a" to ToolSchema.Str(nullable = true), required = emptyList())

        assertEquals(StrictCheck.Eligible, StrictSchemaCheck.check(input))
    }

    @Test
    fun requiredNullable_isIneligibleBecauseNullBecomesMissing() {
        val input = obj("a" to ToolSchema.Str(nullable = true))

        val violation = violations(input).single()

        assertEquals("params.a", violation.path)
        assertTrue(violation.message.contains("required and nullable"))
    }

    @Test
    fun requiredNullable_isFoundInNestedObjectsAndArrays() {
        val inner = obj("note" to ToolSchema.Str(nullable = true))
        val input = obj("items" to ToolSchema.Arr(inner))

        assertEquals("params.items[].note", violations(input).single().path)
    }

    @Test
    fun depth_isLimitedToTenLevels() {
        assertEquals(StrictCheck.Eligible, StrictSchemaCheck.check(nested(StrictSchemaCheck.MAX_DEPTH)))

        val violation = violations(nested(StrictSchemaCheck.MAX_DEPTH + 1)).single()
        assertTrue(violation.message.contains("deeper"))
    }

    @Test
    fun propertyCount_isLimited() {
        val many = (1..StrictSchemaCheck.MAX_PROPERTIES + 1).associate { "p$it" to ToolSchema.Bool() as ToolSchema }

        val violation = violations(ToolSchema.Obj(many, emptyList())).single()

        assertTrue(violation.message.contains("properties"))
    }

    @Test
    fun enumValues_areCountedAcrossTheSchema() {
        val values = (1..StrictSchemaCheck.MAX_ENUM_VALUES / 2 + 1).map { "v$it" }
        val input = obj("a" to ToolSchema.Str(enumValues = values), "b" to ToolSchema.Integer(enumValues = (1..values.size).toList()))

        assertTrue(violations(input).any { it.message.contains("enum values") })
    }

    @Test
    fun namesAndEnumCharacters_areLimited() {
        val longValue = "x".repeat(StrictSchemaCheck.MAX_NAME_AND_ENUM_CHARS)
        val input = obj("a" to ToolSchema.Str(enumValues = listOf(longValue, "y")))

        assertTrue(violations(input).any { it.message.contains("characters") })
    }
}
