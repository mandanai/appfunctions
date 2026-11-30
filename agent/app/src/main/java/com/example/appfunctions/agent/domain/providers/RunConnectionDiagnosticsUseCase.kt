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

import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.llm.configuration.ProfileProblem
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderProfileJson
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.configuration.ToolCallingMode
import com.example.appfunctions.agent.llm.configuration.toReasoningEffort
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.GenerationOptions
import com.example.appfunctions.agent.llm.core.GenerationParameter
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.core.LlmRequest
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.core.ModelProbeResult
import com.example.appfunctions.agent.llm.core.Support
import com.example.appfunctions.agent.llm.core.TokenUsage
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject
import kotlin.time.TimeSource

sealed interface DiagnosticsOutcome {
    /** The draft has problems, so no request was made. */
    data class Invalid(val problems: List<ProfileProblem>) : DiagnosticsOutcome

    data class Completed(val report: DiagnosticsReport) : DiagnosticsOutcome
}

/**
 * Tests a provider profile that need not be saved, one step at a time, so the person sees which part
 * is wrong. Only [DiagnosticScope.FULL] asks a model for anything, and only when the person asks.
 *
 * The tool-calling step offers a synthetic tool and only reads which tool the model names: this class
 * has no way to execute a tool, so a test can never run a real AppFunction.
 */
class RunConnectionDiagnosticsUseCase
    @Inject
    constructor(
        private val manageProfiles: ManageProviderProfilesUseCase,
        private val providerFactory: LlmProviderFactory,
        private val syntheticTool: SyntheticTestTool,
    ) {
        suspend operator fun invoke(
            draft: ProviderProfile,
            typedSecret: Secret?,
            headerSecrets: Map<String, SecretEdit>,
            scope: DiagnosticScope,
        ): DiagnosticsOutcome =
            when (val prepared = manageProfiles.prepare(draft, typedSecret, headerSecrets)) {
                is PreparedProvider.Invalid -> DiagnosticsOutcome.Invalid(prepared.problems)
                is PreparedProvider.Ready -> {
                    val report = Run(draft, providerFactory.create(prepared.configuration), scope).execute()
                    manageProfiles.recordDiagnostics(draft, report)
                    DiagnosticsOutcome.Completed(report)
                }
            }

        private inner class Run(
            private val profile: ProviderProfile,
            private val provider: LlmProvider,
            private val scope: DiagnosticScope,
        ) {
            private val results = linkedMapOf<DiagnosticStep, StepResult>()
            private val model = profile.modelId?.trim()?.takeIf { it.isNotEmpty() }
            private val capabilities = provider.capabilitiesFor(model.orEmpty())
            private var listedCount: Int? = null
            private var usage: TokenUsage? = null
            private var toolCallSeen: Boolean? = null
            private var ignored = emptyList<GenerationParameter>()

            private fun record(
                step: DiagnosticStep,
                status: DiagnosticStatus,
                latencyMillis: Long? = null,
                finding: DiagnosticFinding? = null,
            ) {
                results[step] = StepResult(step, status, latencyMillis, finding)
            }

            private fun skipRest(from: DiagnosticStep) {
                DiagnosticStep.entries.filter { it > from }.forEach {
                    if (it !in results) record(it, DiagnosticStatus.SKIPPED, finding = DiagnosticFinding.EarlierStepFailed)
                }
            }

            suspend fun execute(): DiagnosticsReport {
                run()
                return DiagnosticsReport(
                    scope = scope,
                    model = model,
                    steps = DiagnosticStep.entries.map { results[it] ?: StepResult(it, DiagnosticStatus.NOT_RUN) },
                    expectedCapabilities = capabilities.takeIf { model != null },
                    observed = ObservedFacts(listedCount, usage, toolCallSeen, ignored),
                )
            }

            private suspend fun run() {
                val clock = TimeSource.Monotonic.markNow()
                val probe = provider.probeModels()
                val listLatency = clock.elapsedNow().inWholeMilliseconds
                var authPending = false
                var listed: List<String>? = null
                when (probe) {
                    is ModelProbeResult.Listed -> {
                        record(DiagnosticStep.REACHABILITY, DiagnosticStatus.PASSED, listLatency)
                        record(DiagnosticStep.AUTHENTICATION, DiagnosticStatus.PASSED, listLatency)
                        listed = probe.ids
                        listedCount = probe.ids.size
                    }
                    ModelProbeResult.NotListed -> {
                        record(DiagnosticStep.REACHABILITY, DiagnosticStatus.PASSED, listLatency)
                        authPending = true
                    }
                    is ModelProbeResult.Failure ->
                        when (val error = probe.error) {
                            is LlmError.Network -> {
                                record(DiagnosticStep.REACHABILITY, DiagnosticStatus.FAILED, finding = DiagnosticFinding.Failed(error))
                                skipRest(DiagnosticStep.REACHABILITY)
                                return
                            }
                            is LlmError.Authentication -> {
                                record(DiagnosticStep.REACHABILITY, DiagnosticStatus.PASSED, listLatency)
                                record(DiagnosticStep.AUTHENTICATION, DiagnosticStatus.FAILED, finding = DiagnosticFinding.Failed(error))
                                skipRest(DiagnosticStep.AUTHENTICATION)
                                return
                            }
                            else -> {
                                record(DiagnosticStep.REACHABILITY, DiagnosticStatus.PASSED, listLatency)
                                record(DiagnosticStep.AUTHENTICATION, DiagnosticStatus.WARNING, finding = DiagnosticFinding.Failed(error))
                                authPending = true
                            }
                        }
                }

                val modelPending = checkModel(listed)
                if (model == null) {
                    skipRest(DiagnosticStep.MODEL)
                    return
                }
                if (authPending && scope == DiagnosticScope.CHECK) {
                    if (DiagnosticStep.AUTHENTICATION !in results) {
                        record(DiagnosticStep.AUTHENTICATION, DiagnosticStatus.WARNING, finding = DiagnosticFinding.ListingUnavailable)
                    }
                }
                if (scope == DiagnosticScope.CHECK) {
                    record(DiagnosticStep.COMPLETION, DiagnosticStatus.NOT_RUN, finding = DiagnosticFinding.NotRequested)
                    record(DiagnosticStep.TOOL_CALLING, DiagnosticStatus.NOT_RUN, finding = DiagnosticFinding.NotRequested)
                    return
                }

                val completed = completion(model, authPending, modelPending)
                if (!completed) {
                    skipRest(DiagnosticStep.COMPLETION)
                    return
                }
                toolCalling(model)
            }

            /** Records the model step; returns whether it still waits for a completion to settle it. */
            private fun checkModel(listed: List<String>?): Boolean {
                val chosen = model
                return when {
                    chosen == null -> {
                        record(DiagnosticStep.MODEL, DiagnosticStatus.FAILED, finding = DiagnosticFinding.NoModelChosen)
                        false
                    }
                    !listed.isNullOrEmpty() -> {
                        val offered = listed.any { it.withoutModelsPrefix() == chosen.withoutModelsPrefix() }
                        if (offered) {
                            record(DiagnosticStep.MODEL, DiagnosticStatus.PASSED)
                        } else {
                            record(DiagnosticStep.MODEL, DiagnosticStatus.WARNING, finding = DiagnosticFinding.ModelNotListed(chosen))
                        }
                        false
                    }
                    else -> {
                        record(DiagnosticStep.MODEL, DiagnosticStatus.WARNING, finding = DiagnosticFinding.ListingUnavailable)
                        true
                    }
                }
            }

            /** Sends the short completion; returns whether the steps after it may run. */
            private suspend fun completion(
                model: String,
                authPending: Boolean,
                modelPending: Boolean,
            ): Boolean {
                val request =
                    LlmRequest(
                        model = model,
                        systemInstruction = COMPLETION_SYSTEM,
                        conversation = listOf(ConversationItem.UserMessage(COMPLETION_PROMPT)),
                        options = generationOptions(maxOutputTokens = COMPLETION_TOKEN_LIMIT),
                    )
                val clock = TimeSource.Monotonic.markNow()
                val response = provider.probe(request)
                val latency = clock.elapsedNow().inWholeMilliseconds
                when (response) {
                    is LlmResponse.Failure -> {
                        val error = response.error
                        record(DiagnosticStep.COMPLETION, DiagnosticStatus.FAILED, finding = DiagnosticFinding.Failed(error))
                        if (authPending && error is LlmError.Authentication) {
                            record(DiagnosticStep.AUTHENTICATION, DiagnosticStatus.FAILED, finding = DiagnosticFinding.Failed(error))
                        }
                        if (modelPending && error is LlmError.InvalidRequest) {
                            record(DiagnosticStep.MODEL, DiagnosticStatus.FAILED, finding = DiagnosticFinding.Failed(error))
                        }
                        return false
                    }
                    is LlmResponse.Success -> {
                        usage = response.usage ?: usage
                        ignored = response.warnings.map { it.parameter }
                        val hasText = response.turn.parts.any { it is AssistantPart.Text && it.text.isNotBlank() }
                        val (status, finding) =
                            when {
                                ignored.isNotEmpty() -> DiagnosticStatus.WARNING to DiagnosticFinding.ParametersIgnored(ignored)
                                !hasText -> DiagnosticStatus.PASSED to DiagnosticFinding.NoTextInReply
                                else -> DiagnosticStatus.PASSED to null
                            }
                        record(DiagnosticStep.COMPLETION, status, latency, finding)
                        if (authPending) record(DiagnosticStep.AUTHENTICATION, DiagnosticStatus.PASSED, latency)
                        if (modelPending) {
                            record(
                                DiagnosticStep.MODEL,
                                DiagnosticStatus.PASSED,
                                latency,
                                DiagnosticFinding.AcceptedByCompletion,
                            )
                        }
                        return true
                    }
                }
            }

            private suspend fun toolCalling(model: String) {
                val toolSupport = capabilities.toolCalling
                when {
                    profile.toolCalling.mode == ToolCallingMode.DISABLED ->
                        record(DiagnosticStep.TOOL_CALLING, DiagnosticStatus.SKIPPED, finding = DiagnosticFinding.ToolsOffInProfile)
                    toolSupport is Support.Unsupported ->
                        record(
                            DiagnosticStep.TOOL_CALLING,
                            DiagnosticStatus.SKIPPED,
                            finding = DiagnosticFinding.ToolsUnsupportedByModel(toolSupport.reason),
                        )
                    else -> probeTool(model)
                }
            }

            private suspend fun probeTool(model: String) {
                val toolSet = syntheticTool.toolSet(capabilities.toolNaming)
                val alias = toolSet.registry.aliasFor(SyntheticTestTool.REF).orEmpty()
                val prompt = "Call $alias with ${SyntheticTestTool.PARAM_VALUE} \"${SyntheticTestTool.EXPECTED_ARGUMENT}\"."
                val request =
                    LlmRequest(
                        model = model,
                        systemInstruction = TOOL_SYSTEM,
                        conversation = listOf(ConversationItem.UserMessage(prompt)),
                        toolSet = toolSet,
                        options = generationOptions(maxOutputTokens = null),
                    )
                val clock = TimeSource.Monotonic.markNow()
                val response = provider.probe(request)
                val latency = clock.elapsedNow().inWholeMilliseconds
                when (response) {
                    is LlmResponse.Failure ->
                        record(DiagnosticStep.TOOL_CALLING, DiagnosticStatus.FAILED, finding = DiagnosticFinding.Failed(response.error))
                    is LlmResponse.Success -> {
                        usage = usage ?: response.usage
                        val call = response.turn.toolCalls.firstOrNull()
                        toolCallSeen = call != null
                        when {
                            call == null ->
                                record(
                                    DiagnosticStep.TOOL_CALLING,
                                    DiagnosticStatus.WARNING,
                                    latency,
                                    DiagnosticFinding.ToolNotCalled,
                                )
                            call.wireName != alias || !call.rawArguments.isJsonObject() ->
                                record(
                                    DiagnosticStep.TOOL_CALLING,
                                    DiagnosticStatus.FAILED,
                                    latency,
                                    DiagnosticFinding.ToolCallMalformed(call.wireName),
                                )
                            else ->
                                record(
                                    DiagnosticStep.TOOL_CALLING,
                                    DiagnosticStatus.PASSED,
                                    latency,
                                    DiagnosticFinding.ToolCallObserved,
                                )
                        }
                    }
                }
            }

            /** What the agent would send for this profile, so the test finds settings the server rejects. */
            private fun generationOptions(maxOutputTokens: Int?) =
                GenerationOptions(
                    temperature = profile.temperature,
                    topP = profile.topP,
                    maxOutputTokens = maxOutputTokens,
                    reasoningEffort = profile.reasoningEffort.toReasoningEffort(),
                    parallelToolCalls = profile.toolCalling.parallelToolCalls,
                )
        }

        private fun String.withoutModelsPrefix() = removePrefix("models/")

        private fun String.isJsonObject(): Boolean =
            try {
                ProviderProfileJson.parseToJsonElement(this) is JsonObject
            } catch (e: SerializationException) {
                false
            } catch (e: IllegalArgumentException) {
                false
            }

        private companion object {
            const val COMPLETION_SYSTEM = "This is a connection test. Answer with one short word."
            const val COMPLETION_PROMPT = "Say OK."
            const val COMPLETION_TOKEN_LIMIT = 64
            const val TOOL_SYSTEM = "This is a connection test. Call the tool you are given exactly once, with the argument the user names."
        }
    }
