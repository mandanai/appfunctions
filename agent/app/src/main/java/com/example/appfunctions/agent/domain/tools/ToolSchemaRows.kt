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

enum class SchemaType { STRING, INTEGER, NUMBER, BOOLEAN, ARRAY, OBJECT }

/**
 * One line of a parameter tree: a parameter, a field of an object, or the items of an array, at [depth].
 * [bits] is the width of an integer or number; [name] is null for the items of an array.
 */
data class SchemaRow(
    val depth: Int,
    val name: String?,
    val type: SchemaType,
    val required: Boolean,
    val nullable: Boolean,
    val description: String,
    val bits: Int? = null,
    val enumValues: List<String> = emptyList(),
    val isFileReference: Boolean = false,
)

/** The parameters of [this] and everything nested in them, in the order the app declared them. */
fun ToolSchema.Obj.parameterRows(): List<SchemaRow> = properties.flatMap { (name, schema) -> schema.rows(name, name in required, 0) }

private fun ToolSchema.rows(
    name: String?,
    required: Boolean,
    depth: Int,
): List<SchemaRow> {
    fun row(
        type: SchemaType,
        bits: Int? = null,
        enumValues: List<String> = emptyList(),
        isFileReference: Boolean = false,
    ) = SchemaRow(depth, name, type, required, nullable, description, bits, enumValues, isFileReference)
    val row =
        when (this) {
            is ToolSchema.Obj -> row(SchemaType.OBJECT)
            is ToolSchema.Arr -> row(SchemaType.ARRAY)
            is ToolSchema.Str -> row(SchemaType.STRING, enumValues = enumValues.orEmpty(), isFileReference = isFileReference)
            is ToolSchema.Integer -> row(SchemaType.INTEGER, bits, enumValues.orEmpty().map { it.toString() })
            is ToolSchema.Num -> row(SchemaType.NUMBER, bits)
            is ToolSchema.Bool -> row(SchemaType.BOOLEAN)
        }
    val children =
        when (this) {
            is ToolSchema.Obj -> properties.flatMap { (child, schema) -> schema.rows(child, child in this.required, depth + 1) }
            is ToolSchema.Arr -> items.rows(null, true, depth + 1)
            else -> emptyList()
        }
    return listOf(row) + children
}
