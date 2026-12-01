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
package com.example.appfunctions.agent.domain.providers

import com.example.appfunctions.agent.llm.core.GenerationParameter
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.ProviderCapabilities
import com.example.appfunctions.agent.llm.core.TokenUsage

/** The checks a connection test makes, each reported on its own and in this order. */
enum class DiagnosticStep { REACHABILITY, AUTHENTICATION, MODEL, COMPLETION, TOOL_CALLING }

/**
 * [CHECK] only reads the server's model list and never asks a model for anything, so it costs no
 * quota; [FULL] also sends a short completion and a tool-calling probe, which may.
 */
enum class DiagnosticScope { CHECK, FULL }

enum class DiagnosticStatus {
    PASSED,

    /** Worked, or could not be settled, with something worth knowing. */
    WARNING,
    FAILED,

    /** Not attempted because an earlier step failed or the feature is off. */
    SKIPPED,

    /** Not part of the requested [DiagnosticScope]. */
    NOT_RUN,
}

/** Why a step ended as it did, as data; the UI turns it into text in the person's language. */
sealed interface DiagnosticFinding {
    data class Failed(val error: LlmError) : DiagnosticFinding

    /** The server has no model list, so this step could only be settled by a completion. */
    data object ListingUnavailable : DiagnosticFinding

    data object NoModelChosen : DiagnosticFinding

    data class ModelNotListed(val model: String) : DiagnosticFinding

    /** The model took the request; a completion was the only way to tell. */
    data object AcceptedByCompletion : DiagnosticFinding

    /** The request worked but the reply has no text, as reasoning models can do on a small limit. */
    data object NoTextInReply : DiagnosticFinding

    data class ParametersIgnored(val parameters: List<GenerationParameter>) : DiagnosticFinding

    data object EarlierStepFailed : DiagnosticFinding

    data object ToolsOffInProfile : DiagnosticFinding

    data class ToolsUnsupportedByModel(val reason: String) : DiagnosticFinding

    /** The model answered in text instead of calling the tool; it may still support tools. */
    data object ToolNotCalled : DiagnosticFinding

    data class ToolCallMalformed(val calledName: String) : DiagnosticFinding

    data object ToolCallObserved : DiagnosticFinding

    data object NotRequested : DiagnosticFinding
}

data class StepResult(
    val step: DiagnosticStep,
    val status: DiagnosticStatus,
    val latencyMillis: Long? = null,
    val finding: DiagnosticFinding? = null,
)

/** What the requests showed, beyond pass or fail. */
data class ObservedFacts(
    val listedModelCount: Int? = null,
    val usage: TokenUsage? = null,
    val toolCallSeen: Boolean? = null,
    val ignoredParameters: List<GenerationParameter> = emptyList(),
)

data class DiagnosticsReport(
    val scope: DiagnosticScope,
    val model: String?,
    val steps: List<StepResult>,
    /** What the app expects of the model, from its settings and name; not something the server said. */
    val expectedCapabilities: ProviderCapabilities?,
    val observed: ObservedFacts,
) {
    fun step(step: DiagnosticStep): StepResult = steps.first { it.step == step }

    val hasFailure: Boolean get() = steps.any { it.status == DiagnosticStatus.FAILED }
}
