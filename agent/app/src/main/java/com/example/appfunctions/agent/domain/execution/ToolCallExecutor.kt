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

import android.app.PendingIntent
import android.util.Log
import androidx.appfunctions.metadata.AppFunctionMetadata
import com.example.appfunctions.agent.data.AgentInternalTools
import com.example.appfunctions.agent.data.ToolDiscoveryTools
import com.example.appfunctions.agent.data.ToolExecutionJournal
import com.example.appfunctions.agent.data.db.entities.MessageAttachment
import com.example.appfunctions.agent.domain.LlmResponsePart
import com.example.appfunctions.agent.domain.ToolOutput
import com.example.appfunctions.agent.domain.appfunction.AppFunctionExceptionFormatter
import com.example.appfunctions.agent.domain.appfunction.ConvertInputToAppFunctionDataUseCase
import com.example.appfunctions.agent.domain.appfunction.ExecuteAppFunctionResult
import com.example.appfunctions.agent.domain.appfunction.ExecuteAppFunctionUseCase
import com.example.appfunctions.agent.domain.appfunction.LoadResultImagesUseCase
import com.example.appfunctions.agent.domain.appfunction.ResolveRemoteFileToLocalUriUseCase
import com.example.appfunctions.agent.domain.appfunction.SkippedResultImage
import com.example.appfunctions.agent.domain.filterNotNullValues
import com.example.appfunctions.agent.domain.tools.BuildToolSetUseCase
import com.example.appfunctions.agent.domain.tools.ToolKind
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.domain.tools.ToolSet
import com.example.appfunctions.agent.domain.tools.ToolSetOptions
import com.example.appfunctions.agent.domain.tools.toToolRef
import com.example.appfunctions.agent.llm.core.ToolOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject

/** The tools declared to the model. Functions loaded through tool discovery are appended for the rest of a turn. */
class ActiveTools(
    var toolSet: ToolSet,
    val options: ToolSetOptions,
)

/** What a batch of calls needs from the turn it belongs to. */
class ToolExecutionContext(
    val threadId: String,
    val activeTools: ActiveTools,
    val progressiveToolDisclosure: Boolean,
    val limits: AgentLoopLimits,
    val ledger: TurnLedger,
    val onInvokingTool: (functionId: String, packageName: String) -> Unit = { _, _ -> },
)

/**
 * The outcome of the calls of one assistant message. [outputs] has exactly one entry per call, in
 * call order; [pendingIntent] is set when a call handed the turn to the user.
 */
data class BatchResult(
    val outputs: List<ToolOutput>,
    val attachments: List<MessageAttachment>,
    val exploredApps: List<String>,
    val discoveredTools: List<AppFunctionMetadata>,
    val invokedAppFunction: Boolean,
    val pendingIntent: PendingIntent?,
)

/** Validates, runs and records the tool calls of one assistant message, whichever provider made them. */
class ToolCallExecutor
    @Inject
    constructor(
        private val resolveRemoteFileToLocalUriUseCase: ResolveRemoteFileToLocalUriUseCase,
        private val convertInputToAppFunctionDataUseCase: ConvertInputToAppFunctionDataUseCase,
        private val executeAppFunctionUseCase: ExecuteAppFunctionUseCase,
        private val loadResultImagesUseCase: LoadResultImagesUseCase,
        private val buildToolSetUseCase: BuildToolSetUseCase,
        private val toolExecutionJournal: ToolExecutionJournal,
    ) {
        /**
         * Runs [calls]. If the caller is cancelled, [onInterrupted] receives one result per call (the ones
         * already answered, a call that was running as uncertain, the rest as not executed) before the
         * cancellation continues, so a cancelled batch is never left with unanswered calls.
         */
        suspend fun execute(
            calls: List<LlmResponsePart>,
            context: ToolExecutionContext,
            onInterrupted: suspend (List<ToolOutput>) -> Unit = {},
        ): BatchResult {
            context.ledger.startBatch()
            return Batch(context, onInterrupted).run(calls)
        }

        private inner class Batch(
            private val context: ToolExecutionContext,
            private val onInterrupted: suspend (List<ToolOutput>) -> Unit,
        ) {
            private val outputs = mutableListOf<ToolOutput>()
            private val attachments = mutableListOf<MessageAttachment>()
            private val exploredApps = mutableListOf<String>()
            private val discoveredTools = mutableListOf<AppFunctionMetadata>()
            private var invokedAppFunction = false
            private var pendingIntent: PendingIntent? = null

            /** True from just before a side-effecting call is sent until its outcome is recorded. */
            private var mayHaveRun = false

            suspend fun run(calls: List<LlmResponsePart>): BatchResult {
                try {
                    runAll(calls)
                } catch (e: CancellationException) {
                    withContext(NonCancellable) { interrupt(calls) }
                    throw e
                }
                return BatchResult(outputs.toList(), attachments.toList(), exploredApps, discoveredTools, invokedAppFunction, pendingIntent)
            }

            /** Answers every call that has no result: the one that was running as uncertain, the others as not run. */
            private suspend fun interrupt(calls: List<LlmResponsePart>) {
                val message = "The request was cancelled"
                val unanswered = calls.filter(::isCall).drop(outputs.size)
                val running = mayHaveRun
                unanswered.forEachIndexed { index, part ->
                    val (functionId, callId, packageName) =
                        when (part) {
                            is LlmResponsePart.ToolCall -> Triple(part.functionId, part.callId, part.packageName)
                            is LlmResponsePart.UnknownToolCall -> Triple(part.name, part.callId, null)
                            is LlmResponsePart.InvalidToolCallArguments -> Triple(part.name, part.callId, null)
                            else -> return@forEachIndexed
                        }
                    outputs +=
                        if (index == 0 && running) {
                            ToolResultEnvelope.output(
                                functionId,
                                callId,
                                ToolOutcome.UNCERTAIN,
                                ToolFailureReason.CANCELLED,
                                "$message while this call was running. It may or may not have taken effect.",
                                packageName,
                            )
                        } else {
                            ToolResultEnvelope.notExecuted(
                                functionId,
                                callId,
                                ToolFailureReason.CANCELLED,
                                "$message before this call started, so it did not run.",
                                packageName,
                            )
                        }
                }
                runCatching {
                    onInterrupted(
                        outputs.toList(),
                    )
                }.onFailure { Log.e(TAG, "Could not save the results of a cancelled batch", it) }
                if (running) {
                    unanswered.firstOrNull()?.let { runCatching { toolExecutionJournal.markFinished(context.threadId, callIdOf(it)) } }
                }
            }

            private fun isCall(part: LlmResponsePart): Boolean =
                part is LlmResponsePart.ToolCall ||
                    part is LlmResponsePart.UnknownToolCall ||
                    part is LlmResponsePart.InvalidToolCallArguments

            private fun callIdOf(part: LlmResponsePart): String =
                when (part) {
                    is LlmResponsePart.ToolCall -> part.callId
                    is LlmResponsePart.UnknownToolCall -> part.callId
                    is LlmResponsePart.InvalidToolCallArguments -> part.callId
                    else -> ""
                }

            private suspend fun runAll(calls: List<LlmResponsePart>) {
                for ((index, part) in calls.withIndex()) {
                    when (part) {
                        is LlmResponsePart.ToolCall -> runCall(part)
                        is LlmResponsePart.UnknownToolCall -> {
                            if (admitted(part.callId, part.name, null, null)) emit(unavailable(part.name, part.callId, null), null, false)
                        }
                        is LlmResponsePart.InvalidToolCallArguments -> {
                            if (admitted(part.callId, part.name, null, null)) {
                                emit(
                                    ToolResultEnvelope.output(
                                        functionId = part.name,
                                        callId = part.callId,
                                        status = ToolOutcome.REJECTED,
                                        reason = ToolFailureReason.INVALID_ARGUMENTS,
                                        message =
                                            "The arguments for '${part.name}' were rejected: ${part.reason}. " +
                                                "Call it again with its arguments as a JSON object.",
                                    ),
                                    null,
                                    false,
                                )
                            }
                        }
                        else -> Unit
                    }
                    if (pendingIntent != null) {
                        skipRemaining(calls, index)
                        break
                    }
                }
            }

            private fun emit(
                output: ToolOutput,
                key: CallKey?,
                sideEffecting: Boolean,
            ) {
                outputs += output
                mayHaveRun = false
                context.ledger.record(output.callId, output.functionId, key, sideEffecting, output.status)
            }

            /** Emits the ledger's denial for the call, if it has one, and tells whether the call may go on. */
            private fun admitted(
                callId: String,
                name: String,
                packageName: String?,
                key: CallKey?,
            ): Boolean =
                when (val admission = context.ledger.admit(callId, key)) {
                    Admission.Allowed -> true
                    is Admission.Denied -> {
                        emit(
                            ToolResultEnvelope.output(name, callId, admission.status, admission.reason, admission.message, packageName),
                            null,
                            false,
                        )
                        false
                    }
                }

            private fun skipRemaining(
                calls: List<LlmResponsePart>,
                index: Int,
            ) {
                val message = "The turn was handed to the user to complete an action, so this call did not run."
                for (part in calls.drop(index + 1)) {
                    val output =
                        when (part) {
                            is LlmResponsePart.ToolCall ->
                                ToolResultEnvelope.notExecuted(
                                    part.functionId,
                                    part.callId,
                                    ToolFailureReason.TURN_HANDED_TO_USER,
                                    message,
                                    part.packageName,
                                )
                            is LlmResponsePart.UnknownToolCall ->
                                ToolResultEnvelope.notExecuted(part.name, part.callId, ToolFailureReason.TURN_HANDED_TO_USER, message)
                            is LlmResponsePart.InvalidToolCallArguments ->
                                ToolResultEnvelope.notExecuted(part.name, part.callId, ToolFailureReason.TURN_HANDED_TO_USER, message)
                            else -> null
                        }
                    if (output != null) emit(output, null, false)
                }
            }

            private suspend fun runCall(toolCall: LlmResponsePart.ToolCall) {
                val ref = ToolRef(toolCall.packageName, toolCall.functionId)
                val key = CallKey.of(ref, toolCall.arguments.filterNotNullValues())
                if (!admitted(toolCall.callId, toolCall.functionId, toolCall.packageName, key)) return

                val declaration = context.activeTools.toolSet.registry.declarationFor(ref)
                if (declaration == null) {
                    emit(unavailable(toolCall.functionId, toolCall.callId, toolCall.packageName), key, false)
                    return
                }
                val matchingTool = declaration.source
                val sideEffecting = declaration.kind == ToolKind.APP_FUNCTION

                val inputs = toolCall.arguments.filterNotNullValues()
                val problems = ToolArgumentValidator.validate(declaration.input, inputs)
                if (problems.isNotEmpty()) {
                    emit(rejectedArguments(toolCall, problems.joinToString("; ")), key, sideEffecting)
                    return
                }
                val duplicateOf = if (sideEffecting) context.ledger.duplicateInBatch(key) else null
                if (duplicateOf != null) {
                    emit(
                        ToolResultEnvelope.output(
                            functionId = toolCall.functionId,
                            callId = toolCall.callId,
                            status = ToolOutcome.REJECTED,
                            reason = ToolFailureReason.DUPLICATE_EXECUTION,
                            message = "Call $duplicateOf in this message already made this exact call, so it was not run twice.",
                            packageName = toolCall.packageName,
                        ),
                        key,
                        sideEffecting,
                    )
                    return
                }

                if (AgentInternalTools.isToolDiscoveryTool(matchingTool)) {
                    if (matchingTool.id == AgentInternalTools.EXPAND_TOOL_DESCRIPTION) {
                        (toolCall.arguments[ToolDiscoveryTools.PARAM_PACKAGE_NAME] as? String)?.let(exploredApps::add)
                    }
                } else {
                    invokedAppFunction = true
                    context.onInvokingTool(toolCall.functionId, toolCall.packageName)
                }

                val appFunctionData =
                    try {
                        val resolved =
                            resolveRemoteFileToLocalUriUseCase(
                                parameters = matchingTool.parameters,
                                components = matchingTool.components,
                                inputs = inputs,
                            )
                        convertInputToAppFunctionDataUseCase(
                            parameters = matchingTool.parameters,
                            components = matchingTool.components,
                            inputs = resolved,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                if (appFunctionData.isFailure) {
                    val exception = appFunctionData.exceptionOrNull()
                    if (exception is CancellationException) throw exception
                    Log.w(TAG, "Failed to convert arguments for ${toolCall.functionId}", exception)
                    emit(rejectedArguments(toolCall, "Failed to convert arguments: $exception"), key, sideEffecting)
                    return
                }

                if (sideEffecting) {
                    mayHaveRun = true
                    try {
                        toolExecutionJournal.markStarted(context.threadId, toolCall.callId, ref, key.argumentsHash)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Could not journal ${toolCall.functionId}; not running it", e)
                        emit(
                            ToolResultEnvelope.notExecuted(
                                toolCall.functionId,
                                toolCall.callId,
                                ToolFailureReason.JOURNAL_UNAVAILABLE,
                                "The call could not be recorded safely, so it was not run.",
                                toolCall.packageName,
                            ),
                            key,
                            sideEffecting,
                        )
                        return
                    }
                }

                val executionResult =
                    withTimeoutOrNull(context.limits.toolTimeoutMillis) {
                        executeAppFunctionUseCase(
                            function = matchingTool,
                            parameters = appFunctionData.getOrThrow(),
                            threadId = context.threadId,
                        )
                    }
                if (executionResult == null) {
                    val seconds = context.limits.toolTimeoutMillis / MILLIS_PER_SECOND
                    emit(
                        if (sideEffecting) {
                            ToolResultEnvelope.output(
                                toolCall.functionId,
                                toolCall.callId,
                                ToolOutcome.UNCERTAIN,
                                ToolFailureReason.TIMEOUT,
                                "The call did not answer within $seconds seconds. It may or may not have taken effect.",
                                toolCall.packageName,
                            )
                        } else {
                            ToolResultEnvelope.output(
                                toolCall.functionId,
                                toolCall.callId,
                                ToolOutcome.FAILED,
                                ToolFailureReason.TIMEOUT,
                                "The call did not answer within $seconds seconds.",
                                toolCall.packageName,
                            )
                        },
                        key,
                        sideEffecting,
                    )
                    finishJournal(toolCall.callId, sideEffecting)
                    return
                }
                when (executionResult) {
                    is ExecuteAppFunctionResult.Data -> {
                        val resultImages = loadResultImagesUseCase(matchingTool, executionResult)
                        val content = capped(executionResult.formattedJson + resultImages.skipped.toNotes())
                        emit(ToolOutput(toolCall.functionId, toolCall.callId, content, resultImages.images), key, sideEffecting)
                        executionResult.toAttachment()?.let(attachments::add)
                    }

                    is ExecuteAppFunctionResult.ToolsDiscovered -> {
                        val active = context.activeTools
                        active.toolSet = buildToolSetUseCase.append(active.toolSet, executionResult.tools, active.options)
                        val declared = executionResult.tools.filter { active.toolSet.registry.declarationFor(it.toToolRef()) != null }
                        val leftOut = executionResult.tools.filter { it !in declared }
                        emit(
                            ToolOutput(
                                toolCall.functionId,
                                toolCall.callId,
                                ToolDiscoveryTools.withBudgetShortfall(executionResult.formattedJson, leftOut.map { it.id }),
                            ),
                            key,
                            sideEffecting,
                        )
                        discoveredTools.addAll(declared)
                    }

                    is ExecuteAppFunctionResult.PendingIntentAction -> {
                        emit(
                            ToolOutput(
                                toolCall.functionId,
                                toolCall.callId,
                                buildJsonObject {
                                    put(
                                        "pending_user_action",
                                        "The app returned an action for the user to complete. It has not been completed yet.",
                                    )
                                }.toString(),
                                status = ToolOutcome.UNCERTAIN,
                                reason = ToolFailureReason.AWAITING_USER,
                            ),
                            key,
                            sideEffecting,
                        )
                        pendingIntent = executionResult.pendingIntent
                    }

                    is ExecuteAppFunctionResult.Error -> {
                        val exception = executionResult.exception
                        if (exception is CancellationException) throw exception
                        val appFunctionException = AppFunctionExceptionFormatter.getAppFunctionException(exception)
                        val output =
                            if (appFunctionException != null) {
                                ToolOutput(
                                    functionId = toolCall.functionId,
                                    callId = toolCall.callId,
                                    result = AppFunctionExceptionFormatter.format(appFunctionException, toolCall.functionId),
                                    status = ToolOutcome.FAILED,
                                    reason = ToolFailureReason.EXECUTION_ERROR,
                                )
                            } else {
                                val errorMessage = "Tool execution failed for ${toolCall.functionId}: ${exception.message}"
                                Log.e(TAG, errorMessage, exception)
                                ToolResultEnvelope.output(
                                    functionId = toolCall.functionId,
                                    callId = toolCall.callId,
                                    status = ToolOutcome.FAILED,
                                    reason = ToolFailureReason.EXECUTION_ERROR,
                                    message = errorMessage,
                                    packageName = toolCall.packageName,
                                )
                            }
                        emit(output, key, sideEffecting)
                    }
                }
                finishJournal(toolCall.callId, sideEffecting)
            }

            private suspend fun finishJournal(
                callId: String,
                sideEffecting: Boolean,
            ) {
                if (!sideEffecting) return
                try {
                    toolExecutionJournal.markFinished(context.threadId, callId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Could not close the journal entry of $callId", e)
                }
            }

            private fun rejectedArguments(
                toolCall: LlmResponsePart.ToolCall,
                problems: String,
            ) = ToolResultEnvelope.output(
                functionId = toolCall.functionId,
                callId = toolCall.callId,
                status = ToolOutcome.REJECTED,
                reason = ToolFailureReason.INVALID_ARGUMENTS,
                message = "The arguments for '${toolCall.functionId}' were rejected: $problems. Fix them and call it again.",
                packageName = toolCall.packageName,
            )

            /** A recoverable result for a call to a function that is not declared in this turn. */
            private fun unavailable(
                name: String,
                callId: String,
                packageName: String?,
            ): ToolOutput {
                val hint =
                    if (context.progressiveToolDisclosure) {
                        " Call ${AgentInternalTools.EXPAND_TOOL_DESCRIPTION} and then " +
                            "${AgentInternalTools.EXPAND_FUNCTION_DECLARATIONS}(package_name, " +
                            "function_ids) to load it before calling it."
                    } else {
                        " Only call the functions declared in this request."
                    }
                return ToolResultEnvelope.output(
                    functionId = name,
                    callId = callId,
                    status = ToolOutcome.REJECTED,
                    reason = ToolFailureReason.UNKNOWN_FUNCTION,
                    message = "Function '$name' is not loaded.$hint",
                    packageName = packageName,
                )
            }

            /** A result over the size limit is replaced by a valid JSON stub carrying its start, never cut mid-token. */
            private fun capped(content: String): String {
                val max = context.limits.maxToolResultChars
                if (content.length <= max) return content
                return buildJsonObject {
                    put("truncated", true)
                    put("original_chars", content.length)
                    put("content_prefix", content.take(max))
                }.toString()
            }
        }

        /** Tells the model which returned images it doesn't get, so it doesn't assume it sees them. */
        private fun List<SkippedResultImage>.toNotes(): String =
            joinToString(separator = "") { skipped ->
                "\nImage ${skipped.uri ?: "in the result"} was not attached because ${skipped.reason}."
            }

        private companion object {
            const val TAG = "ToolCallExecutor"
            const val MILLIS_PER_SECOND = 1000L
        }
    }
