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

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.appfunctions.agent.domain.tools.ExecutionMode
import com.example.appfunctions.agent.domain.tools.ObserveToolExposureUseCase
import com.example.appfunctions.agent.domain.tools.ToolDeclaration
import com.example.appfunctions.agent.domain.tools.ToolInspection
import com.example.appfunctions.agent.domain.tools.ToolPolicy
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.domain.tools.ToolSchema
import com.example.appfunctions.agent.domain.tools.UpdateToolExposureUseCase
import com.example.appfunctions.agent.domain.tools.parameterRows
import com.example.appfunctions.agent.llm.gemini.GeminiToolRenderer
import com.example.appfunctions.agent.llm.openai.OpenAiToolRenderer
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject

/** ViewModel for inspecting one function: its parameters, the tool declaration it becomes, and how the agent treats it. */
@HiltViewModel
class FunctionDetailViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        observeToolExposure: ObserveToolExposureUseCase,
        private val updateToolExposure: UpdateToolExposureUseCase,
        private val openAiRenderer: OpenAiToolRenderer,
        private val geminiRenderer: GeminiToolRenderer,
    ) : ViewModel() {
        private val ref: ToolRef? =
            savedStateHandle.get<String>(ARG_PACKAGE)?.let { pkg -> savedStateHandle.get<String>(ARG_FUNCTION)?.let { ToolRef(pkg, it) } }
        private val dialect = MutableStateFlow(ToolDialect.OPENAI)

        val uiState: StateFlow<FunctionDetailUiState> =
            combine(observeToolExposure(flowOf(null)), dialect) { inspection, chosen -> build(inspection, chosen) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), FunctionDetailUiState())

        fun onDialectChange(chosen: ToolDialect) {
            dialect.value = chosen
        }

        fun onExecutionModeChange(mode: ExecutionMode) {
            val function = uiState.value.function ?: return
            viewModelScope.launch { updateToolExposure.setExecutionMode(function.ref, mode, function.policy) }
        }

        fun onPolicyChange(policy: ToolPolicy) {
            val function = ref ?: return
            viewModelScope.launch { updateToolExposure.setPolicy(function, policy) }
        }

        fun onPolicyClear() {
            val function = ref ?: return
            viewModelScope.launch { updateToolExposure.clearPolicy(function) }
        }

        private fun build(
            inspection: ToolInspection,
            chosen: ToolDialect,
        ): FunctionDetailUiState {
            if (!inspection.isLoaded) return FunctionDetailUiState(dialect = chosen)
            val app = inspection.apps.firstOrNull { it.packageName == ref?.packageName }
            val function = app?.functions?.firstOrNull { it.ref == ref }
            if (app == null || function == null) return FunctionDetailUiState(phase = DetailPhase.NOT_FOUND, dialect = chosen)
            val declaration = function.declaration
            return FunctionDetailUiState(
                phase = DetailPhase.READY,
                appLabel = app.label,
                function = function,
                schemaLabel = declaration?.source?.schema?.let { "${it.category}/${it.name} v${it.version}" },
                parameters = declaration?.input?.parameterRows().orEmpty(),
                returns = declaration?.returns(),
                openAiJson = declaration?.let { PRETTY.encodeToString(JsonObject.serializer(), openAiRenderer.render(it, strict = false)) },
                geminiJson = declaration?.let { PRETTY.encodeToString(JsonObject.serializer(), geminiRenderer.render(it, strict = false)) },
                dialect = chosen,
            )
        }

        private fun ToolDeclaration.returns(): ReturnsInfo? =
            output?.let { ReturnsInfo(it.description, it.note, (it.schema as? ToolSchema.Obj)?.parameterRows().orEmpty()) }

        companion object {
            const val ARG_PACKAGE = "package"
            const val ARG_FUNCTION = "function"
            private const val STOP_TIMEOUT_MILLIS = 5_000L
            private val PRETTY = Json { prettyPrint = true }
        }
    }
