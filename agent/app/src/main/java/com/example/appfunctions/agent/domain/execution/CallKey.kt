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

import com.example.appfunctions.agent.domain.tools.ToolRef
import java.math.BigDecimal
import java.security.MessageDigest

/** What makes two calls the same: the function and its arguments, compared as values rather than as text. */
data class CallKey(
    val ref: ToolRef,
    val arguments: String,
) {
    /** A stable digest of the arguments, so a record can tell calls apart without keeping their content. */
    val argumentsHash: String
        get() = MessageDigest.getInstance("SHA-256").digest(arguments.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        fun of(
            ref: ToolRef,
            arguments: Map<String, Any?>,
        ) = CallKey(ref, canonical(arguments))

        private fun canonical(value: Any?): String =
            when (value) {
                null -> "null"
                is Map<*, *> ->
                    value.entries
                        .map { it.key.toString() to it.value }
                        .filter { it.second != null }
                        .sortedBy { it.first }
                        .joinToString(",", "{", "}") { (key, v) -> "${quote(key)}:${canonical(v)}" }
                is List<*> -> value.joinToString(",", "[", "]") { canonical(it) }
                is Number -> BigDecimal(value.toString()).stripTrailingZeros().toPlainString()
                is String -> quote(value)
                else -> value.toString()
            }

        private fun quote(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}
