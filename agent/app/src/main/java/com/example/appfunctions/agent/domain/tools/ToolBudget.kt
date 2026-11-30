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

/** What one request may carry of tool declarations. */
data class ToolBudget(
    val maxTools: Int,
    val maxMetadataChars: Int,
)

/** What a set of declarations takes up as sent. */
data class ToolUsage(
    val count: Int = 0,
    val chars: Int = 0,
)

/**
 * Orders tools for the budget: the agent's own tools first, then the app the message is aimed at,
 * then pinned apps, then the rest by package and function id.
 */
data class ToolPriority(
    val targetPackage: String? = null,
    val pinnedPackages: Set<String> = emptySet(),
) {
    fun comparator(): Comparator<ToolDeclaration> = compareBy<ToolDeclaration> { rank(it) }.thenBy { it.ref }

    private fun rank(declaration: ToolDeclaration): Int =
        when {
            declaration.kind == ToolKind.DISCOVERY -> 0
            declaration.kind == ToolKind.INTERNAL -> 1
            declaration.ref.packageName == targetPackage -> 2
            declaration.ref.packageName in pinnedPackages -> 3
            else -> 4
        }
}

/**
 * How a tool set is put together beyond what the app functions say about themselves.
 *
 * @property strictSchemas Whether the provider takes strict schemas; the tools whose schema allows it are then marked.
 * @property sizeOf The characters a declaration takes up in a request to the provider, strict form or not.
 */
data class ToolSetOptions(
    val exposure: ToolExposurePolicy = ToolExposurePolicy.OPEN,
    val strictSchemas: Boolean = false,
    val budget: ToolBudget? = null,
    val priority: ToolPriority = ToolPriority(),
    val sizeOf: (ToolDeclaration, Boolean) -> Int = { _, _ -> 0 },
)
