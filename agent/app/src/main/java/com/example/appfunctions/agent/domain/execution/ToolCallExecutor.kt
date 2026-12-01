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
import com.example.appfunctions.agent.domain.appfunction.ResultImages
import com.example.appfunctions.agent.domain.appfunction.SkippedResultImage
import com.example.appfunctions.agent.domain.diagnostics.SchemaReason
import com.example.appfunctions.agent.domain.diagnostics.TraceEvents
import com.example.appfunctions.agent.domain.diagnostics.TraceHandle
import com.example.appfunctions.agent.domain.filterNotNullValues
import com.example.appfunctions.agent.domain.policy.DataPolicyFilter
import com.example.appfunctions.agent.domain.policy.DataPolicySource
import com.example.appfunctions.agent.domain.tools.BuildToolSetUseCase
import com.example.appfunctions.agent.domain.tools.ResolvedPolicy
import com.example.appfunctions.agent.domain.tools.ToolDeclaration
import com.example.appfunctions.agent.domain.tools.ToolPolicy
import com.example.appfunctions.agent.domain.tools.ToolPolicyResolver
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.domain.tools.ToolSchema
import com.example.appfunctions.agent.domain.tools.ToolSet
import com.example.appfunctions.agent.domain.tools.ToolSetOptions
import com.example.appfunctions.agent.domain.tools.toToolRef
import com.example.appfunctions.agent.llm.core.ToolOutcome
import com.example.appfunctions.agent.llm.mapping.toJsonElement
import com.example.appfunctions.agent.llm.security.Redactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
    val policies: ToolPolicyResolver = ToolPolicyResolver.DEFAULT,
    val confirmationGate: ConfirmationGate? = null,
    /** Whether the person has always allowed a function since [policies] was resolved, so a grant given mid-turn applies at once. */
    val alwaysAllowed: suspend (ToolRef) -> Boolean = { false },
    val clock: TurnClock = TurnClock(),
    /** Whether a call that returns an action for the user ends the batch; a voice session carries on instead. */
    val stopsAfterPendingIntent: Boolean = true,
    val onAwaitingConfirmation: suspend (functionId: String, packageName: String) -> Unit = { _, _ -> },
    val onInvokingTool: suspend (functionId: String, packageName: String) -> Unit = { _, _ -> },
    /** Where the steps of this batch are recorded for diagnostics. */
    val trace: TraceHandle = TraceHandle.NONE,
)

/**
 * The outcome of the calls of one assistant message. [outputs] has exactly one entry per call, in
 * call order; [pendingIntents] are the actions calls returned for the user to complete, in call order.
 */
data class BatchResult(
    val outputs: List<ToolOutput>,
    val attachments: List<MessageAttachment>,
    val exploredApps: List<String>,
    val discoveredTools: List<AppFunctionMetadata>,
    val invokedAppFunction: Boolean,
    val pendingIntents: List<PendingAction>,
) {
    val pendingIntent: PendingIntent? get() = pendingIntents.firstOrNull()?.intent
}

/** An action the function of [callId] returned for the user to complete. */
data class PendingAction(
    val callId: String,
    val intent: PendingIntent,
)

/** A call that is settled without running, or one that is ready to run. */
private sealed interface Slot {
    class Done(val output: ToolOutput, val key: CallKey?, val sideEffecting: Boolean) : Slot

    class Run(val prepared: Prepared) : Slot
}

/** A call ready to run with exactly [inputs]; a confirmation shows these same inputs. */
private class Prepared(
    val toolCall: LlmResponsePart.ToolCall,
    val ref: ToolRef,
    val key: CallKey,
    val declaration: ToolDeclaration,
    val resolved: ResolvedPolicy,
    val inputs: Map<String, Any>,
    val agentAddedParameter: String?,
) {
    val policy: ToolPolicy get() = resolved.policy
}

/** What running a call produced, before it is applied to the batch in call order. */
private class Performed(
    val output: ToolOutput?,
    val data: ExecuteAppFunctionResult.Data? = null,
    val discovery: ExecuteAppFunctionResult.ToolsDiscovered? = null,
    val pendingIntent: PendingIntent? = null,
    val journalOpen: Boolean = false,
) {
    /** How long [ToolCallExecutor] took to run the call, set once it has. */
    var durationMillis: Long? = null
}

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
        private val dataPolicySource: DataPolicySource = DataPolicySource.OPEN,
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
            private val pendingActions = mutableListOf<PendingAction>()

            /** True from just before a side-effecting call is sent until its outcome is recorded. */
            private var mayHaveRun = false
            private var runningKey: CallKey? = null

            suspend fun run(calls: List<LlmResponsePart>): BatchResult {
                try {
                    runAll(calls)
                } catch (e: CancellationException) {
                    withContext(NonCancellable) { interrupt(calls) }
                    throw e
                }
                return BatchResult(
                    outputs.toList(),
                    attachments.toList(),
                    exploredApps,
                    discoveredTools,
                    invokedAppFunction,
                    pendingActions.toList(),
                )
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
                    val output =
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
                    outputs += output
                    val key = runningKey.takeIf { index == 0 && running }
                    context.ledger.record(callId, functionId, key, key != null, output.status)
                    key?.let(context.ledger::markUncertain)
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
                val slots = mutableListOf<Slot>()

                // Runs the calls waiting in [slots] together, then answers them in call order.
                suspend fun flush() {
                    val waiting = slots.filterIsInstance<Slot.Run>()
                    val performed = coroutineScope { waiting.map { async { perform(it.prepared) } }.awaitAll() }
                    var next = 0
                    for (slot in slots) {
                        when (slot) {
                            is Slot.Done -> emit(slot.output, slot.key, slot.sideEffecting)
                            is Slot.Run -> apply(slot.prepared, performed[next++])
                        }
                    }
                    slots.clear()
                }

                for ((index, part) in calls.withIndex()) {
                    val slot = slotFor(part) ?: continue
                    recordValidation(slot)
                    if (slot is Slot.Run && !slot.prepared.resolved.runsInParallel) {
                        flush()
                        if (handedToUser()) {
                            skipRemaining(calls, index - 1)
                            return
                        }
                        if (confirmed(slot.prepared)) runAlone(slot.prepared)
                    } else {
                        slots += slot
                    }
                    if (handedToUser()) {
                        flush()
                        skipRemaining(calls, index)
                        return
                    }
                }
                flush()
            }

            /**
             * Asks the person first when the local policy or an earlier unknown outcome needs it; a call they
             * decline, leave unanswered or already declined this turn is settled here and not run.
             */
            private suspend fun confirmed(prepared: Prepared): Boolean {
                val previousOutcomeUnknown = prepared.policy.isSideEffecting && context.ledger.wasUncertain(prepared.key)
                val reason =
                    when {
                        previousOutcomeUnknown -> ConfirmationReason.PREVIOUS_OUTCOME_UNKNOWN
                        prepared.resolved.needsConfirmation -> ConfirmationReason.POLICY
                        else -> return true
                    }
                val toolCall = prepared.toolCall
                if (context.ledger.wasDenied(prepared.key)) {
                    emit(
                        ToolResultEnvelope.output(
                            toolCall.functionId,
                            toolCall.callId,
                            ToolOutcome.REJECTED,
                            ToolFailureReason.USER_DENIED,
                            "The user already declined this exact call in this turn, so it did not run. Do not ask again.",
                            toolCall.packageName,
                        ),
                        prepared.key,
                        prepared.policy.isSideEffecting,
                    )
                    return false
                }
                if (reason == ConfirmationReason.POLICY && context.alwaysAllowed(prepared.ref)) return true
                val gate = context.confirmationGate
                val decision =
                    if (gate == null) {
                        null
                    } else {
                        context.onAwaitingConfirmation(toolCall.functionId, toolCall.packageName)
                        context.trace.record(TraceEvents.confirmationRequested(toolCall.functionId, toolCall.callId))
                        val waitStarted = context.clock.nowMillis()
                        val answer =
                            try {
                                gate.request(
                                    ConfirmationRequest(
                                        threadId = context.threadId,
                                        callId = toolCall.callId,
                                        ref = prepared.ref,
                                        risk = prepared.resolved.risk,
                                        source = prepared.resolved.source,
                                        note = prepared.policy.note,
                                        arguments = shownArguments(prepared),
                                        reason = reason,
                                        timeoutMillis = context.limits.confirmationTimeoutMillis,
                                    ),
                                )
                            } finally {
                                context.ledger.addPausedTime(context.clock.nowMillis() - waitStarted)
                            }
                        context.trace.record(TraceEvents.confirmationResolved(answer.name, context.clock.nowMillis() - waitStarted))
                        answer
                    }
                if (decision == ConfirmationDecision.CONFIRMED) return true
                if (decision == ConfirmationDecision.DENIED) context.ledger.markDenied(prepared.key)
                val (status, failure, message) =
                    when (decision) {
                        ConfirmationDecision.DENIED ->
                            Triple(
                                ToolOutcome.REJECTED,
                                ToolFailureReason.USER_DENIED,
                                "The user declined this call, so it did not run. Do not retry it unless the user asks.",
                            )
                        ConfirmationDecision.EXPIRED ->
                            Triple(
                                ToolOutcome.NOT_EXECUTED,
                                ToolFailureReason.CONFIRMATION_EXPIRED,
                                "The user did not answer, so this call did not run.",
                            )
                        else ->
                            Triple(
                                ToolOutcome.NOT_EXECUTED,
                                ToolFailureReason.CONFIRMATION_UNAVAILABLE,
                                "This call needs the user's approval, which cannot be asked for here, so it did not run.",
                            )
                    }
                emit(
                    ToolResultEnvelope.output(toolCall.functionId, toolCall.callId, status, failure, message, toolCall.packageName),
                    prepared.key,
                    prepared.policy.isSideEffecting,
                )
                return false
            }

            /** Whether the turn passed to the user, so the calls still waiting are not run. */
            private fun handedToUser() = context.stopsAfterPendingIntent && pendingActions.isNotEmpty()

            private suspend fun runAlone(prepared: Prepared) {
                val performed = perform(prepared)
                apply(prepared, performed)
            }

            private suspend fun recordValidation(slot: Slot) {
                when (slot) {
                    is Slot.Run ->
                        context.trace.record(
                            TraceEvents.toolCallValidated(slot.prepared.toolCall.functionId, slot.prepared.toolCall.callId),
                        )
                    is Slot.Done ->
                        context.trace.record(
                            TraceEvents.toolCallRejected(
                                slot.output.functionId,
                                slot.output.callId,
                                slot.output.reason ?: ToolFailureReason.EXECUTION_ERROR,
                            ),
                        )
                }
            }

            /** Checks a call before it runs and settles it right away if it can't, so only runnable calls are left to run. */
            private fun slotFor(part: LlmResponsePart): Slot? =
                when (part) {
                    is LlmResponsePart.ToolCall -> prepare(part)
                    is LlmResponsePart.UnknownToolCall ->
                        denial(part.callId, part.name, null, null) ?: Slot.Done(unavailable(part.name, part.callId, null), null, false)
                    is LlmResponsePart.InvalidToolCallArguments ->
                        denial(part.callId, part.name, null, null)
                            ?: Slot.Done(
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
                    else -> null
                }

            private fun emit(
                output: ToolOutput,
                key: CallKey?,
                sideEffecting: Boolean,
            ) {
                outputs += output
                mayHaveRun = false
                runningKey = null
                context.ledger.record(output.callId, output.functionId, key, sideEffecting, output.status)
                if (key != null && output.status == ToolOutcome.UNCERTAIN && output.reason != ToolFailureReason.AWAITING_USER) {
                    context.ledger.markUncertain(key)
                }
            }

            /** The ledger's refusal of the call as a settled slot, or null when the call may go on. */
            private fun denial(
                callId: String,
                name: String,
                packageName: String?,
                key: CallKey?,
            ): Slot.Done? =
                when (val admission = context.ledger.admit(callId, key)) {
                    Admission.Allowed -> null
                    is Admission.Denied ->
                        Slot.Done(
                            ToolResultEnvelope.output(name, callId, admission.status, admission.reason, admission.message, packageName),
                            null,
                            false,
                        )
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

            private fun prepare(toolCall: LlmResponsePart.ToolCall): Slot {
                val ref = ToolRef(toolCall.packageName, toolCall.functionId)
                val modelInputs = toolCall.arguments.filterNotNullValues()
                val key = CallKey.of(ref, modelInputs)
                denial(toolCall.callId, toolCall.functionId, toolCall.packageName, key)?.let { return it }

                val declaration =
                    context.activeTools.toolSet.registry.declarationFor(ref)
                        ?: return Slot.Done(unavailable(toolCall.functionId, toolCall.callId, toolCall.packageName), key, false)
                val resolved = context.policies.resolve(declaration.ref, declaration.kind)
                val sideEffecting = resolved.isSideEffecting

                val inputs = withIdempotencyKey(declaration, resolved.policy, key, modelInputs)
                val problems = ToolArgumentValidator.validate(declaration.input, inputs)
                if (problems.isNotEmpty()) {
                    return Slot.Done(rejectedArguments(toolCall, problems.joinToString("; ")), key, sideEffecting)
                }
                val duplicateOf = if (sideEffecting) context.ledger.duplicateInBatch(key) else null
                if (duplicateOf != null) {
                    return Slot.Done(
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
                }
                val agentAdded = (inputs.keys - modelInputs.keys).firstOrNull()
                return Slot.Run(Prepared(toolCall, ref, key, declaration, resolved, inputs, agentAdded))
            }

            /** The arguments as the call will run with them, untruncated, so what is approved is what runs. */
            private fun shownArguments(prepared: Prepared): List<ShownArgument> =
                prepared.inputs.entries.map { (name, value) ->
                    val shown = value as? String ?: value.toJsonElement().toString()
                    ShownArgument(name, shown, addedByAgent = name == prepared.agentAddedParameter)
                }

            /** Adds the key the function was told to take, unless the model supplied one. No other argument is ever invented. */
            private fun withIdempotencyKey(
                declaration: ToolDeclaration,
                policy: ToolPolicy,
                key: CallKey,
                inputs: Map<String, Any>,
            ): Map<String, Any> {
                val parameter = policy.idempotencyKeyParameter ?: return inputs
                if (declaration.input.properties[parameter] !is ToolSchema.Str || parameter in inputs) return inputs
                return inputs + (
                    parameter to "idem-" +
                        CallKey(
                            key.ref,
                            "${context.threadId}|${key.arguments}",
                        ).argumentsHash.take(IDEMPOTENCY_KEY_CHARS)
                )
            }

            /** Runs one prepared call and times it. It touches no shared state, so calls that may run together can. */
            private suspend fun perform(prepared: Prepared): Performed {
                context.trace.record(TraceEvents.executionStarted(prepared.toolCall.functionId, prepared.toolCall.callId))
                val started = context.clock.nowMillis()
                return performCall(prepared).also { it.durationMillis = context.clock.nowMillis() - started }
            }

            private suspend fun performCall(prepared: Prepared): Performed {
                val toolCall = prepared.toolCall
                val matchingTool = prepared.declaration.source
                val sideEffecting = prepared.policy.isSideEffecting

                if (!AgentInternalTools.isToolDiscoveryTool(matchingTool)) {
                    context.onInvokingTool(toolCall.functionId, toolCall.packageName)
                }

                val appFunctionData =
                    try {
                        val resolved =
                            resolveRemoteFileToLocalUriUseCase(
                                parameters = matchingTool.parameters,
                                components = matchingTool.components,
                                inputs = prepared.inputs,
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
                    val reason = Redactor.Default.redactText(exception.toString())
                    Log.w(TAG, "Failed to convert arguments for ${toolCall.functionId}: $reason")
                    return Performed(rejectedArguments(toolCall, "Failed to convert arguments: $reason"))
                }

                if (sideEffecting) {
                    mayHaveRun = true
                    runningKey = prepared.key
                    try {
                        toolExecutionJournal.markStarted(context.threadId, toolCall.callId, prepared.ref, prepared.key.argumentsHash)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Could not journal ${toolCall.functionId}; not running it", e)
                        return Performed(
                            ToolResultEnvelope.notExecuted(
                                toolCall.functionId,
                                toolCall.callId,
                                ToolFailureReason.JOURNAL_UNAVAILABLE,
                                "The call could not be recorded safely, so it was not run.",
                                toolCall.packageName,
                            ),
                        )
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
                    val output =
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
                        }
                    return Performed(output, journalOpen = sideEffecting)
                }
                return when (executionResult) {
                    is ExecuteAppFunctionResult.Data -> Performed(null, data = executionResult, journalOpen = sideEffecting)
                    is ExecuteAppFunctionResult.ToolsDiscovered -> Performed(null, discovery = executionResult, journalOpen = sideEffecting)
                    is ExecuteAppFunctionResult.PendingIntentAction ->
                        Performed(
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
                            pendingIntent = executionResult.pendingIntent,
                            journalOpen = sideEffecting,
                        )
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
                                val errorMessage =
                                    "Tool execution failed for ${toolCall.functionId}: ${Redactor.Default.redactText(
                                        exception.message.orEmpty(),
                                    )}"
                                Log.e(TAG, "$errorMessage (${exception.javaClass.simpleName})")
                                ToolResultEnvelope.output(
                                    functionId = toolCall.functionId,
                                    callId = toolCall.callId,
                                    status = ToolOutcome.FAILED,
                                    reason = ToolFailureReason.EXECUTION_ERROR,
                                    message = errorMessage,
                                    packageName = toolCall.packageName,
                                )
                            }
                        val rule = dataPolicySource.current().ruleFor(matchingTool.packageName, matchingTool.id)
                        Performed(output.copy(result = DataPolicyFilter.error(output.result, rule)), journalOpen = sideEffecting)
                    }
                }
            }

            /** Adds what [performed] produced to the batch, in call order, and closes the call's journal entry. */
            private suspend fun apply(
                prepared: Prepared,
                performed: Performed,
            ) {
                val toolCall = prepared.toolCall
                val sideEffecting = prepared.policy.isSideEffecting
                val matchingTool = prepared.declaration.source
                if (AgentInternalTools.isToolDiscoveryTool(matchingTool)) {
                    if (matchingTool.id == AgentInternalTools.EXPAND_TOOL_DESCRIPTION) {
                        (toolCall.arguments[ToolDiscoveryTools.PARAM_PACKAGE_NAME] as? String)?.let(exploredApps::add)
                    }
                } else {
                    invokedAppFunction = true
                }
                val data = performed.data
                val discovery = performed.discovery

                fun ToolOutput.timed() = if (durationMillis == null) copy(durationMillis = performed.durationMillis) else this
                when {
                    data != null -> {
                        val rule = dataPolicySource.current().ruleFor(matchingTool.packageName, matchingTool.id)
                        val resultImages =
                            if (DataPolicyFilter.allowsImages(
                                    rule,
                                )
                            ) {
                                loadResultImagesUseCase(matchingTool, data)
                            } else {
                                ResultImages(emptyList(), emptyList())
                            }
                        val content = capped(DataPolicyFilter.result(data.formattedJson, rule) + resultImages.skipped.toNotes())
                        emit(
                            ToolOutput(toolCall.functionId, toolCall.callId, content, resultImages.images).timed(),
                            prepared.key,
                            sideEffecting,
                        )
                        data.toAttachment()?.let(attachments::add)
                    }
                    discovery != null -> {
                        val active = context.activeTools
                        active.toolSet = buildToolSetUseCase.append(active.toolSet, discovery.tools, active.options)
                        val declared = discovery.tools.filter { active.toolSet.registry.declarationFor(it.toToolRef()) != null }
                        context.trace.record(
                            TraceEvents.toolSchemaGenerated(
                                active.toolSet.registry.declarations.size,
                                active.toolSet.cutByBudget,
                                SchemaReason.DISCOVERED,
                            ),
                        )
                        val leftOut = discovery.tools.filter { it !in declared }
                        emit(
                            ToolOutput(
                                toolCall.functionId,
                                toolCall.callId,
                                ToolDiscoveryTools.withBudgetShortfall(discovery.formattedJson, leftOut.map { it.id }),
                            ).timed(),
                            prepared.key,
                            sideEffecting,
                        )
                        discoveredTools.addAll(declared)
                    }
                    else -> emit(checkNotNull(performed.output).timed(), prepared.key, sideEffecting)
                }
                outputs.lastOrNull()?.let {
                    context.trace.record(
                        TraceEvents.executionCompleted(
                            toolCall.functionId,
                            toolCall.callId,
                            performed.durationMillis ?: 0,
                            it.status,
                            it.reason,
                        ),
                    )
                }
                performed.pendingIntent?.let { pendingActions += PendingAction(toolCall.callId, it) }
                if (performed.journalOpen) finishJournal(toolCall.callId, sideEffecting)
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
            const val IDEMPOTENCY_KEY_CHARS = 32
        }
    }
