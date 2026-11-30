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

import java.util.Locale

/** Which functions the tool list shows, by what the agent would do with them. */
enum class FunctionFilter {
    ALL,

    /** The model would be offered it. */
    OFFERED,

    /** Turned off by the person: hidden, not allowed, or its app disconnected. */
    BLOCKED,

    /** Can't be offered at all: rejected, disabled by the system, or over the budget. */
    UNAVAILABLE,

    /** Calls wait for the person's approval. */
    ASKS,
}

private fun InspectedFunction.matches(filter: FunctionFilter): Boolean =
    when (filter) {
        FunctionFilter.ALL -> true
        FunctionFilter.OFFERED -> availability == ToolAvailability.Exposed
        FunctionFilter.BLOCKED -> isHidden || (availability is ToolAvailability.Excluded && availability.reason != ExclusionReason.BUDGET)
        FunctionFilter.UNAVAILABLE ->
            availability is ToolAvailability.Rejected ||
                availability == ToolAvailability.SystemDisabled ||
                (availability is ToolAvailability.Excluded && availability.reason == ExclusionReason.BUDGET)
        FunctionFilter.ASKS -> !isHidden && needsConfirmation
    }

/** Lowercased for comparing; `Locale.ROOT` so the result never depends on the device language, and Thai has no case to fold. */
private fun String.folded(): String = lowercase(Locale.ROOT)

/**
 * The apps and functions matching [query] and [filter]. Every word of the query has to appear in the app's
 * name or package, or in the function's id, name for the model or description; an app that matches by
 * itself keeps all the functions the [filter] lets through.
 */
fun List<InspectedApp>.filterBy(
    query: String,
    filter: FunctionFilter,
): List<InspectedApp> {
    val words = query.folded().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty() && filter == FunctionFilter.ALL) return this
    return mapNotNull { app ->
        val appText = "${app.label} ${app.packageName}".folded()
        val functions =
            app.functions.filter { function ->
                val text = "$appText ${function.ref.functionId} ${function.alias.orEmpty()} ${function.description}".folded()
                function.matches(filter) && words.all { it in text }
            }
        app.takeIf { functions.isNotEmpty() }?.copy(functions = functions)
    }
}
