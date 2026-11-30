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
package com.example.appfunctions.agent.domain.execution

import com.example.appfunctions.agent.domain.tools.ToolSchema
import java.math.BigDecimal

/** Checks a call's arguments against the declared schema before anything is converted or sent. */
object ToolArgumentValidator {
    /** The problems with [arguments], each naming the parameter; empty when the call may go ahead. */
    fun validate(
        schema: ToolSchema.Obj,
        arguments: Map<String, Any?>,
    ): List<String> = buildList { checkObject(schema, arguments, "", this) }

    private fun checkObject(
        schema: ToolSchema.Obj,
        value: Map<*, *>,
        path: String,
        problems: MutableList<String>,
    ) {
        for (name in schema.required) {
            val property = schema.properties[name]
            if (value[name] == null && property?.nullable != true) problems += "'${path + name}' is required"
        }
        for ((key, element) in value) {
            val name = key.toString()
            val property = schema.properties[name]
            when {
                property == null ->
                    problems += "'${path + name}' is not a parameter; the parameters are ${schema.properties.keys.joinToString()}"
                element != null -> check(property, element, "$path$name", problems)
            }
        }
    }

    private fun check(
        schema: ToolSchema,
        value: Any,
        path: String,
        problems: MutableList<String>,
    ) {
        when (schema) {
            is ToolSchema.Obj ->
                if (value is Map<*, *>) checkObject(schema, value, "$path.", problems) else problems += "'$path' must be an object"
            is ToolSchema.Arr ->
                if (value is List<*>) {
                    value.forEachIndexed { index, item -> if (item != null) check(schema.items, item, "$path[$index]", problems) }
                } else {
                    problems += "'$path' must be an array"
                }
            is ToolSchema.Str ->
                when {
                    value !is String -> problems += "'$path' must be a string"
                    schema.enumValues != null && value !in schema.enumValues ->
                        problems += "'$path' must be one of ${schema.enumValues.joinToString()}"
                }
            is ToolSchema.Integer ->
                when {
                    !isWholeNumber(value) -> problems += "'$path' must be an integer"
                    schema.enumValues != null && (value as Number).toInt() !in schema.enumValues ->
                        problems += "'$path' must be one of ${schema.enumValues.joinToString()}"
                }
            is ToolSchema.Num -> if (value !is Number) problems += "'$path' must be a number"
            is ToolSchema.Bool -> if (value !is Boolean) problems += "'$path' must be true or false"
        }
    }

    private fun isWholeNumber(value: Any): Boolean =
        when (value) {
            is Long, is Int, is Short, is Byte -> true
            is Number -> BigDecimal(value.toString()).stripTrailingZeros().scale() <= 0
            else -> false
        }
}
