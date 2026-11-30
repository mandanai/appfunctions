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

import androidx.appfunctions.metadata.AppFunctionMetadata

/** The identity of an AppFunction: the only thing execution resolves a tool call to. */
data class ToolRef(
    val packageName: String,
    val functionId: String,
) : Comparable<ToolRef> {
    /** A stable `package/function` key for persistence; the package name never contains a slash. */
    val key: String get() = "$packageName/$functionId"

    override fun compareTo(other: ToolRef): Int = compareValuesBy(this, other, ToolRef::packageName, ToolRef::functionId)

    companion object {
        fun fromKey(key: String): ToolRef? {
            val separator = key.indexOf('/')
            if (separator <= 0 || separator == key.lastIndex) return null
            return ToolRef(key.substring(0, separator), key.substring(separator + 1))
        }
    }
}

fun AppFunctionMetadata.toToolRef(): ToolRef = ToolRef(packageName, id)
