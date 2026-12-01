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

enum class ToolKind {
    APP_FUNCTION,
    INTERNAL,
    DISCOVERY,
}

/** Something about a tool worth showing to a developer that doesn't stop it being exposed. */
data class ToolWarning(
    val path: String,
    val message: String,
)

/**
 * What a function returns, for inspection only: it never decides whether a tool is exposed, so
 * functions returning a `PendingIntent` or nothing keep working. [schema] is null when the return
 * type can't be described, and [note] then says why.
 */
data class ToolOutputInfo(
    val description: String,
    val schema: ToolSchema?,
    val note: String? = null,
)

/** A mapped function that has no wire name yet. */
data class ToolCandidate(
    val ref: ToolRef,
    val kind: ToolKind,
    val description: String,
    val input: ToolSchema.Obj,
    val output: ToolOutputInfo?,
    val warnings: List<ToolWarning>,
    val source: AppFunctionMetadata,
)

/** The candidate with every piece of description text removed: what a function is called and takes, nothing about what it is for. */
fun ToolCandidate.withoutDescriptions(): ToolCandidate =
    copy(
        description = "",
        input = input.withoutDescriptions() as ToolSchema.Obj,
        output = output?.copy(description = "", schema = output.schema?.withoutDescriptions()),
    )

private fun ToolSchema.withoutDescriptions(): ToolSchema =
    when (this) {
        is ToolSchema.Obj -> copy(description = "", properties = properties.mapValues { it.value.withoutDescriptions() })
        is ToolSchema.Arr -> copy(description = "", items = items.withoutDescriptions())
        else -> withDescription("")
    }

/** A [ToolCandidate] under the [alias] the model sees. */
data class ToolDeclaration(
    val alias: String,
    val candidate: ToolCandidate,
) {
    val ref: ToolRef get() = candidate.ref
    val kind: ToolKind get() = candidate.kind
    val description: String get() = candidate.description
    val input: ToolSchema.Obj get() = candidate.input
    val output: ToolOutputInfo? get() = candidate.output
    val warnings: List<ToolWarning> get() = candidate.warnings
    val source: AppFunctionMetadata get() = candidate.source

    val requiredParameters: List<String> get() = input.required
    val optionalParameters: List<String> get() = input.optional
}

/** A function that can't be exposed, and where in its metadata the problem is. */
data class RejectedTool(
    val ref: ToolRef,
    val path: String,
    val typeName: String?,
    val reason: String,
) {
    /** The reason with where in the function's metadata it applies, for a message to the model or a developer. */
    val summary: String get() = "$reason (at $path)"
}

enum class ExclusionReason {
    BUDGET,
    HIDDEN,
    NOT_ALLOWLISTED,
    DISCONNECTED,
    DATA_POLICY,
}

/** A function that could be exposed but wasn't, by policy or budget. */
data class ExcludedTool(
    val ref: ToolRef,
    val reason: ExclusionReason,
)
