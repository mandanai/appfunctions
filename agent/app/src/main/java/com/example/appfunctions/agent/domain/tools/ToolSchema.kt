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

import kotlinx.serialization.json.JsonElement

/**
 * A provider-neutral parameter schema. Renderers turn it into a provider's dialect; nothing here
 * knows about JSON Schema keywords. AppFunctions metadata declares no default values, so
 * [default] is null for schemas mapped from it.
 */
sealed interface ToolSchema {
    val description: String
    val nullable: Boolean
    val default: JsonElement?

    fun withDescription(description: String): ToolSchema =
        when (this) {
            is Obj -> copy(description = description)
            is Arr -> copy(description = description)
            is Str -> copy(description = description)
            is Integer -> copy(description = description)
            is Num -> copy(description = description)
            is Bool -> copy(description = description)
        }

    fun withNullable(nullable: Boolean): ToolSchema =
        when (this) {
            is Obj -> copy(nullable = nullable)
            is Arr -> copy(nullable = nullable)
            is Str -> copy(nullable = nullable)
            is Integer -> copy(nullable = nullable)
            is Num -> copy(nullable = nullable)
            is Bool -> copy(nullable = nullable)
        }

    /** Properties keep the order the app declared them in. */
    data class Obj(
        val properties: Map<String, ToolSchema>,
        val required: List<String>,
        override val description: String = "",
        override val nullable: Boolean = false,
        override val default: JsonElement? = null,
    ) : ToolSchema {
        val optional: List<String> get() = properties.keys.filter { it !in required }
    }

    data class Arr(
        val items: ToolSchema,
        override val description: String = "",
        override val nullable: Boolean = false,
        override val default: JsonElement? = null,
    ) : ToolSchema

    /** [isFileReference] marks a value the agent resolves to a local content URI before the call. */
    data class Str(
        val enumValues: List<String>? = null,
        val pattern: String? = null,
        val format: String? = null,
        val isFileReference: Boolean = false,
        override val description: String = "",
        override val nullable: Boolean = false,
        override val default: JsonElement? = null,
    ) : ToolSchema

    data class Integer(
        val bits: Int = 32,
        val enumValues: List<Int>? = null,
        override val description: String = "",
        override val nullable: Boolean = false,
        override val default: JsonElement? = null,
    ) : ToolSchema

    data class Num(
        val bits: Int = 64,
        override val description: String = "",
        override val nullable: Boolean = false,
        override val default: JsonElement? = null,
    ) : ToolSchema

    data class Bool(
        override val description: String = "",
        override val nullable: Boolean = false,
        override val default: JsonElement? = null,
    ) : ToolSchema
}
