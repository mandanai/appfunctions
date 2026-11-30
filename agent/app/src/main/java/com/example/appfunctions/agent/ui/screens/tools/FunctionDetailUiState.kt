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
package com.example.appfunctions.agent.ui.screens.tools

import com.example.appfunctions.agent.domain.tools.InspectedFunction
import com.example.appfunctions.agent.domain.tools.SchemaRow

enum class DetailPhase { LOADING, READY, NOT_FOUND }

/** The wording a provider's API uses for a tool declaration. */
enum class ToolDialect { OPENAI, GEMINI }

/** What a function returns, for reading only. */
data class ReturnsInfo(
    val description: String,
    val note: String?,
    val rows: List<SchemaRow>,
)

/**
 * One function inspected in full: what the app says about it, its parameters as a tree, and the tool
 * declaration a request would carry, in either provider's dialect. [openAiJson] and [geminiJson] are
 * null for a function that can't be declared.
 */
data class FunctionDetailUiState(
    val phase: DetailPhase = DetailPhase.LOADING,
    val appLabel: String = "",
    val function: InspectedFunction? = null,
    val schemaLabel: String? = null,
    val parameters: List<SchemaRow> = emptyList(),
    val returns: ReturnsInfo? = null,
    val openAiJson: String? = null,
    val geminiJson: String? = null,
    val dialect: ToolDialect = ToolDialect.OPENAI,
) {
    val shownJson: String? get() = if (dialect == ToolDialect.OPENAI) openAiJson else geminiJson
}
