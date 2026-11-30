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

sealed interface StrictCheck {
    data object Eligible : StrictCheck

    data class Ineligible(val violations: List<ToolWarning>) : StrictCheck
}

/**
 * Whether a tool's input can be sent with OpenAI `strict: true` function calling, whose rules are
 * those of Structured Outputs: every object closed and fully required, optional values expressed as
 * nullable, at most 10 levels of nesting, 5000 properties, 1000 enum values and 120,000 characters
 * of names and enum values.
 *
 * [ToolSchema] has no `allOf`, `not` or conditional keywords, so those can't occur. A string `format`
 * outside the supported list is not a violation: renderers omit it, which loses a hint, not validity.
 */
object StrictSchemaCheck {
    const val MAX_DEPTH = 10
    const val MAX_PROPERTIES = 5000
    const val MAX_ENUM_VALUES = 1000
    const val MAX_NAME_AND_ENUM_CHARS = 120_000

    fun check(input: ToolSchema.Obj): StrictCheck {
        val state = State()
        state.visit(input, path = AppFunctionSchemaMapper.ROOT_PATH, depth = 1)
        if (state.properties > MAX_PROPERTIES) {
            state.violations +=
                ToolWarning(
                    AppFunctionSchemaMapper.ROOT_PATH,
                    "Has ${state.properties} properties, over the limit of $MAX_PROPERTIES",
                )
        }
        if (state.enumValues > MAX_ENUM_VALUES) {
            state.violations +=
                ToolWarning(
                    AppFunctionSchemaMapper.ROOT_PATH,
                    "Has ${state.enumValues} enum values, over the limit of $MAX_ENUM_VALUES",
                )
        }
        if (state.chars > MAX_NAME_AND_ENUM_CHARS) {
            state.violations +=
                ToolWarning(
                    AppFunctionSchemaMapper.ROOT_PATH,
                    "Names and enum values total ${state.chars} characters, over the limit of $MAX_NAME_AND_ENUM_CHARS",
                )
        }
        return if (state.violations.isEmpty()) StrictCheck.Eligible else StrictCheck.Ineligible(state.violations.toList())
    }

    private class State {
        val violations = mutableListOf<ToolWarning>()
        var properties = 0
        var enumValues = 0
        var chars = 0

        fun visit(
            schema: ToolSchema,
            path: String,
            depth: Int,
        ) {
            if (depth > MAX_DEPTH && (schema is ToolSchema.Obj || schema is ToolSchema.Arr)) {
                violations += ToolWarning(path, "Nests deeper than $MAX_DEPTH levels")
                return
            }
            when (schema) {
                is ToolSchema.Obj -> {
                    for ((name, property) in schema.properties) {
                        properties++
                        chars += name.length
                        val propertyPath = "$path.$name"
                        if (name in schema.required && property.nullable) {
                            violations +=
                                ToolWarning(
                                    propertyPath,
                                    "Is required and nullable: a null is dropped before the call, so it would arrive as missing",
                                )
                        }
                        visit(property, propertyPath, depth + 1)
                    }
                }
                is ToolSchema.Arr -> visit(schema.items, "$path[]", depth + 1)
                is ToolSchema.Str -> schema.enumValues?.let { values -> count(values.size, values.sumOf { it.length }) }
                is ToolSchema.Integer -> schema.enumValues?.let { values -> count(values.size, values.sumOf { it.toString().length }) }
                is ToolSchema.Num, is ToolSchema.Bool -> Unit
            }
        }

        private fun count(
            values: Int,
            characters: Int,
        ) {
            enumValues += values
            chars += characters
        }
    }
}
