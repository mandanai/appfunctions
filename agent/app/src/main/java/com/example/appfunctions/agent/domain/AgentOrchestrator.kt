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
package com.example.appfunctions.agent.domain

import android.util.Log
import androidx.appfunctions.metadata.AppFunctionMetadata
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.SettingsRepository
import com.example.appfunctions.agent.data.currentExposurePolicy
import com.example.appfunctions.agent.data.db.entities.MessageAttachment
import com.example.appfunctions.agent.data.db.entities.MessageEntity
import com.example.appfunctions.agent.data.db.entities.MessageProcessingStatus
import com.example.appfunctions.agent.data.db.entities.MessageRole
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.domain.appfunction.GetAppFunctionsParams
import com.example.appfunctions.agent.domain.appfunction.GetAppFunctionsUseCase
import com.example.appfunctions.agent.domain.chat.ChatNotice
import com.example.appfunctions.agent.domain.chat.ChatNoticeKind
import com.example.appfunctions.agent.domain.chat.ManageConversationUseCase
import com.example.appfunctions.agent.domain.chat.ManageThreadsUseCase
import com.example.appfunctions.agent.domain.chat.ObservePendingMessagesUseCase
import com.example.appfunctions.agent.domain.chat.SendMessageUseCase
import com.example.appfunctions.agent.domain.chat.TurnStats
import com.example.appfunctions.agent.domain.chat.TurnUsage
import com.example.appfunctions.agent.domain.chat.UpdateMessageParams
import com.example.appfunctions.agent.domain.chat.UpdateMessageUseCase
import com.example.appfunctions.agent.domain.chat.toNotice
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticErrorCategory
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsRecorder
import com.example.appfunctions.agent.domain.diagnostics.PayloadInspectionStore
import com.example.appfunctions.agent.domain.diagnostics.RunKind
import com.example.appfunctions.agent.domain.diagnostics.RunOutcome
import com.example.appfunctions.agent.domain.diagnostics.RunStatus
import com.example.appfunctions.agent.domain.diagnostics.SchemaReason
import com.example.appfunctions.agent.domain.diagnostics.TraceEvents
import com.example.appfunctions.agent.domain.diagnostics.TraceHandle
import com.example.appfunctions.agent.domain.diagnostics.runProviderOf
import com.example.appfunctions.agent.domain.diagnostics.toDiagnosticCategory
import com.example.appfunctions.agent.domain.execution.ActiveTools
import com.example.appfunctions.agent.domain.execution.AgentLoopLimits
import com.example.appfunctions.agent.domain.execution.AgentLoopLimitsProvider
import com.example.appfunctions.agent.domain.execution.ConfirmationGate
import com.example.appfunctions.agent.domain.execution.ToolCallExecutor
import com.example.appfunctions.agent.domain.execution.ToolExecutionContext
import com.example.appfunctions.agent.domain.execution.ToolFailureReason
import com.example.appfunctions.agent.domain.execution.ToolResultEnvelope
import com.example.appfunctions.agent.domain.execution.TurnClock
import com.example.appfunctions.agent.domain.execution.TurnLedger
import com.example.appfunctions.agent.domain.execution.UncertainCalls
import com.example.appfunctions.agent.domain.pendingintent.SavePendingIntentUseCase
import com.example.appfunctions.agent.domain.tools.BuildToolSetUseCase
import com.example.appfunctions.agent.domain.tools.ObserveToolPolicyResolverUseCase
import com.example.appfunctions.agent.domain.tools.ToolBudget
import com.example.appfunctions.agent.domain.tools.ToolKind
import com.example.appfunctions.agent.domain.tools.ToolPolicyResolver
import com.example.appfunctions.agent.domain.tools.ToolPriority
import com.example.appfunctions.agent.domain.tools.ToolSet
import com.example.appfunctions.agent.domain.tools.ToolSetOptions
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderResolver
import com.example.appfunctions.agent.llm.configuration.toReasoningEffort
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.FinishReason
import com.example.appfunctions.agent.llm.core.GenerationOptions
import com.example.appfunctions.agent.llm.core.GenerationParameter
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.core.LlmRequest
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.core.chatStreamed
import com.example.appfunctions.agent.llm.core.isSupported
import com.example.appfunctions.agent.llm.mapping.toLlmResponsePart
import com.example.appfunctions.agent.llm.mapping.toToolResults
import com.example.appfunctions.agent.llm.security.Redactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Orchestrates the interaction between the LLM, AppFunctions, and the chat repository. */
@Singleton
class AgentOrchestrator
    @Inject
    constructor(
        private val manageThreadsUseCase: ManageThreadsUseCase,
        private val observePendingMessagesUseCase: ObservePendingMessagesUseCase,
        private val sendMessageUseCase: SendMessageUseCase,
        private val updateMessageUseCase: UpdateMessageUseCase,
        private val manageConversationUseCase: ManageConversationUseCase,
        private val llmProviderFactory: LlmProviderFactory,
        private val providerResolver: ProviderResolver,
        private val settingsRepository: SettingsRepository,
        private val getAppFunctionsUseCase: GetAppFunctionsUseCase,
        private val buildToolSetUseCase: BuildToolSetUseCase,
        private val toolCallExecutor: ToolCallExecutor,
        private val savePendingIntentUseCase: SavePendingIntentUseCase,
        private val loopLimitsProvider: AgentLoopLimitsProvider,
        private val turnClock: TurnClock,
        private val confirmationGate: ConfirmationGate,
        private val toolPolicyResolver: ObserveToolPolicyResolverUseCase,
        private val diagnosticsRecorder: DiagnosticsRecorder,
        private val payloadInspection: PayloadInspectionStore,
    ) {
        private val _status = MutableStateFlow<AgentStatus>(AgentStatus.Idle)
        private val threadStatuses = MutableStateFlow<Map<String, AgentStatus>>(emptyMap())
        private val turns = ConcurrentHashMap<String, Job>()
        private val ledgers = ConcurrentHashMap<String, TurnLedger>()
        private val trackers = ConcurrentHashMap<String, TurnTracker>()
        private val stopRequested = ConcurrentHashMap.newKeySet<String>()

        /** The current status of the agent, whichever thread it is working on. */
        val status: StateFlow<AgentStatus> = _status.asStateFlow()

        /** The status of the turn running on [threadId]: progress and Stop belong to the conversation whose turn it is. */
        fun statusOf(threadId: String): Flow<AgentStatus> = threadStatuses.map { it[threadId] ?: AgentStatus.Idle }.distinctUntilChanged()

        private fun setStatus(
            threadId: String,
            status: AgentStatus,
        ) {
            _status.value = status
            threadStatuses.update { if (status == AgentStatus.Idle) it - threadId else it + (threadId to status) }
        }

        /** What one turn has used so far: its model calls' tokens, when it started, and the last message it wrote. */
        private class TurnTracker(val startedAt: Long) {
            val usage = TurnUsage()
            var lastAssistantMessageId: String? = null
            var statsWritten = false
        }

        private fun statsOf(
            threadId: String,
            ledger: TurnLedger?,
        ): TurnStats? {
            val tracker = trackers[threadId] ?: return null
            return tracker.usage.toStats(turnClock.nowMillis() - tracker.startedAt - (ledger?.pausedMillis ?: 0))
        }

        /**
         * Observes messages for a specific thread and processes any pending agent responses. This
         * method suspends and collects messages until cancelled.
         */
        suspend fun observeAndProcessMessages(threadId: String) =
            coroutineScope {
                val threadStateFlow =
                    manageThreadsUseCase.getThread(
                        threadId,
                    ).stateIn(this, SharingStarted.Eagerly, null)

                observePendingMessagesUseCase(threadId).collect { message ->
                    if (message != null) {
                        val thread = threadStateFlow.filterNotNull().first()
                        runCancellableTurn(message, thread)
                    }
                }
            }

        /** Runs the turn as a child of its own, so [cancelCurrentTurn] ends it while this keeps watching the thread. */
        private suspend fun runCancellableTurn(
            message: MessageEntity,
            thread: ThreadEntity,
        ) = coroutineScope {
            val turn = launch { processMessage(message, thread) }
            turns[thread.threadId] = turn
            try {
                turn.join()
            } finally {
                turns.remove(thread.threadId, turn)
            }
            val stoppedByUser = stopRequested.remove(thread.threadId) && turn.isCancelled
            if (stoppedByUser) {
                val ledger = ledgers.remove(thread.threadId)
                val summary = ledger?.summary().orEmpty()
                completeMessage(
                    message.messageId,
                    message.threadId,
                    STOPPED_BY_USER + summaryLines(summary),
                    MessageProcessingStatus.PROCESSED,
                    notice = ChatNotice(ChatNoticeKind.STOPPED_BY_USER),
                    stats = statsOf(thread.threadId, ledger),
                )
            }
            ledgers.remove(thread.threadId)
            trackers.remove(thread.threadId)
        }

        /** Stops what the agent is doing for [threadId]; the calls that were running are recorded as having an unknown outcome. */
        fun cancelCurrentTurn(threadId: String) {
            val turn = turns[threadId] ?: return
            stopRequested += threadId
            turn.cancel()
        }

        private fun summaryLines(summary: String) = if (summary.isEmpty()) "" else "\nWhat the tool calls did:\n$summary"

        private suspend fun processMessage(
            message: MessageEntity,
            thread: ThreadEntity,
        ) {
            setStatus(thread.threadId, AgentStatus.Thinking)
            val trace = diagnosticsRecorder.begin(RunKind.CHAT, thread.threadId, message.messageId)
            trace.record(TraceEvents.messageReceived())
            var outcome = RunOutcome(RunStatus.SUCCEEDED)

            try {
                // The profile and settings the thread is bound to are read once here; a rebind, edit or
                // credential change made while this message runs applies from the next message.
                val snapshot = thread.providerSnapshot ?: bindLegacyThread(thread)
                if (snapshot == null) {
                    outcome = RunOutcome(RunStatus.PROVIDER_UNAVAILABLE, DiagnosticErrorCategory.CONFIGURATION)
                    completeMessageWithError(
                        message.messageId,
                        message.threadId,
                        "${thread.llmModel.providerName.displayName} is not configured. Check its settings.",
                        ChatNotice(ChatNoticeKind.PROVIDER_NOT_CONFIGURED, listOf(thread.llmModel.providerName.displayName)),
                    )
                    setStatus(thread.threadId, AgentStatus.Idle)
                    return
                }
                var configuration: ProviderConfiguration? = null
                val llmProvider =
                    when (val result = llmProviderFactory.getProvider(snapshot)) {
                        is ProviderResult.Ready -> {
                            configuration = result.configuration
                            result.provider
                        }
                        is ProviderResult.Unavailable -> {
                            outcome = RunOutcome(RunStatus.PROVIDER_UNAVAILABLE, DiagnosticErrorCategory.CONFIGURATION)
                            trace.setProvider(runProviderOf(snapshot, thread.llmModel.modelName))
                            completeMessageWithError(
                                message.messageId,
                                message.threadId,
                                result.message,
                                ChatNotice(ChatNoticeKind.PROVIDER_UNAVAILABLE, listOf(result.message)),
                            )
                            setStatus(thread.threadId, AgentStatus.Idle)
                            return
                        }
                    }

                val targetPackage = message.targetPackageName
                val targetPackageNames =
                    if (targetPackage != null) {
                        setOf(targetPackage)
                    } else {
                        null
                    }

                // Messages targeting a single app skip progressive disclosure to avoid extra
                // round trips; the target app's functions are sent in full.
                var progressiveToolDisclosure =
                    targetPackage == null && settingsRepository.progressiveToolDisclosure.first()

                // A profile that turns tool calling off gets no tools at all, discovery and internal ones included.
                val capabilities = llmProvider.capabilitiesFor(thread.llmModel.modelName)
                val toolCallingEnabled = capabilities.toolCalling.isSupported
                configuration?.let { trace.setProvider(runProviderOf(it, thread.llmModel.modelName, capabilities)) }
                val toolOptions =
                    ToolSetOptions(
                        exposure = settingsRepository.currentExposurePolicy(),
                        strictSchemas = capabilities.strictToolSchemas.isSupported,
                        budget = ToolBudget(snapshot.toolCalling.maxTools, snapshot.toolCalling.maxToolMetadataChars),
                        priority = ToolPriority(targetPackage, settingsRepository.pinnedApps.first()),
                        sizeOf = { declaration, strict -> llmProvider.toolDeclarationSize(declaration, strict) },
                    )

                // The image tool sends its prompt to Gemini, so another provider's conversation gets it only by the person's say-so.
                val allowImageGeneration =
                    snapshot.providerType == LlmProviderName.GEMINI || settingsRepository.geminiImagePromptsAllowed.first()

                suspend fun loadFunctions(progressive: Boolean) =
                    if (toolCallingEnabled) {
                        getAppFunctionsUseCase(
                            GetAppFunctionsParams(
                                targetPackageNames = targetPackageNames,
                                isEnabled = true,
                                isConnected = true,
                                includeInternalTools = true,
                                progressiveToolDisclosure = progressive,
                                exposedOnly = true,
                                allowImageGeneration = allowImageGeneration,
                            ),
                        ).first().values.flatten()
                    } else {
                        emptyList()
                    }

                val discoveryStarted = turnClock.nowMillis()
                val discovered = loadFunctions(progressiveToolDisclosure)
                trace.record(
                    TraceEvents.discoveryCompleted(discovered.size, turnClock.nowMillis() - discoveryStarted, progressiveToolDisclosure),
                )
                var toolSet = buildToolSetUseCase.build(discovered, capabilities.toolNaming, toolOptions)
                trace.record(TraceEvents.toolSchemaGenerated(toolSet.registry.declarations.size, toolSet.cutByBudget, SchemaReason.INITIAL))
                // Too many functions to declare in full: let the model load the ones it needs instead.
                if (!progressiveToolDisclosure && targetPackage == null && toolSet.cutByBudget) {
                    progressiveToolDisclosure = true
                    val fallbackStarted = turnClock.nowMillis()
                    val fallbackFunctions = loadFunctions(true)
                    trace.record(TraceEvents.discoveryCompleted(fallbackFunctions.size, turnClock.nowMillis() - fallbackStarted, true))
                    toolSet =
                        buildToolSetUseCase.build(
                            fallbackFunctions,
                            capabilities.toolNaming,
                            toolOptions,
                        ).copy(disclosureFallback = true)
                    trace.record(
                        TraceEvents.toolSchemaGenerated(
                            toolSet.registry.declarations.size,
                            toolSet.cutByBudget,
                            SchemaReason.BUDGET_FALLBACK,
                        ),
                    )
                }

                outcome =
                    runInteractionLoop(
                        limits = loopLimitsProvider.current(),
                        policies = toolPolicyResolver.current(),
                        message = message,
                        thread = thread,
                        profile = snapshot,
                        llmProvider = llmProvider,
                        toolSet = toolSet,
                        toolOptions = toolOptions,
                        progressiveToolDisclosure = progressiveToolDisclosure,
                        initialInput = message.textContent,
                        trace = trace,
                    )

                setStatus(thread.threadId, AgentStatus.Idle)
            } catch (e: CancellationException) {
                outcome = RunOutcome(RunStatus.CANCELLED, DiagnosticErrorCategory.CANCELLED)
                setStatus(thread.threadId, AgentStatus.Idle)
                throw e
            } catch (e: Exception) {
                outcome = RunOutcome(RunStatus.FAILED, DiagnosticErrorCategory.UNEXPECTED)
                val safeMessage = e.message?.let(Redactor.Default::redactText)
                Log.e(TAG, "Error processing message: ${safeMessage.orEmpty()} (${e.javaClass.simpleName})")
                completeMessageWithError(
                    message.messageId,
                    message.threadId,
                    safeMessage ?: "Unknown error occurred",
                    ChatNotice(ChatNoticeKind.UNEXPECTED_ERROR, listOfNotNull(safeMessage)),
                    statsOf(thread.threadId, ledgers[thread.threadId]),
                )
                setStatus(thread.threadId, AgentStatus.Idle)
            } finally {
                trace.end(outcome.status, outcome.category)
            }
        }

        /** Binds a thread from before profiles existed to the profile its provider type falls back to, and returns it. */
        private suspend fun bindLegacyThread(thread: ThreadEntity): ProviderProfile? {
            val profile = providerResolver.profileFor(thread.llmModel.providerName) ?: return null
            manageThreadsUseCase.rebindThread(thread.threadId, profile, thread.llmModel)
            return profile
        }

        private suspend fun runInteractionLoop(
            limits: AgentLoopLimits,
            policies: ToolPolicyResolver,
            message: MessageEntity,
            thread: ThreadEntity,
            profile: ProviderProfile,
            llmProvider: LlmProvider,
            toolSet: ToolSet,
            toolOptions: ToolSetOptions,
            progressiveToolDisclosure: Boolean,
            initialInput: String,
            trace: TraceHandle,
        ): RunOutcome {
            val modelName = thread.llmModel.modelName
            val capabilities = llmProvider.capabilitiesFor(modelName)
            val options =
                GenerationOptions(
                    temperature = profile.temperature,
                    topP = profile.topP,
                    maxOutputTokens = profile.maxOutputTokens,
                    reasoningEffort = profile.reasoningEffort.toReasoningEffort(),
                    serviceTier = settingsRepository.serviceTier.first().takeIf { capabilities.supports(GenerationParameter.SERVICE_TIER) },
                    parallelToolCalls = profile.toolCalling.parallelToolCalls,
                )
            val streamResponses = profile.streaming && capabilities.streaming.isSupported

            val conversation = manageConversationUseCase.load(thread).toMutableList()
            val userItem = ConversationItem.UserMessage(initialInput)
            if (conversation.lastOrNull() != userItem) {
                manageConversationUseCase.append(thread.threadId, listOf(userItem))
                conversation += userItem
            }
            var continueLoop = true
            val capturedAttachments = mutableListOf<MessageAttachment>()
            // Tools declared to the model. Functions loaded through tool discovery are appended for
            // the rest of this agent turn only; nothing is kept across messages.
            val activeTools = ActiveTools(toolSet, toolOptions)

            if (progressiveToolDisclosure && toolSet.registry.declarations.any { it.kind == ToolKind.DISCOVERY }) {
                setStatus(thread.threadId, AgentStatus.CheckingCapabilities)
            }

            val ledger = TurnLedger(limits, UncertainCalls.from(conversation))
            ledgers[thread.threadId] = ledger
            val startedAt = turnClock.nowMillis()
            val tracker = TurnTracker(startedAt)
            trackers[thread.threadId] = tracker
            var rounds = 0
            var outcome = RunOutcome(RunStatus.SUCCEEDED)
            while (continueLoop) {
                val stopReason =
                    when {
                        ++rounds > limits.maxModelRounds ->
                            StopReason(
                                "Stopped after ${limits.maxModelRounds} model calls without a final answer.",
                                ChatNotice(ChatNoticeKind.MODEL_ROUND_LIMIT, listOf(limits.maxModelRounds.toString())),
                            )
                        turnClock.nowMillis() - startedAt - ledger.pausedMillis > limits.maxTurnDurationMillis -> {
                            val seconds = limits.maxTurnDurationMillis / MILLIS_PER_SECOND
                            StopReason(
                                "Stopped because the turn took longer than $seconds seconds.",
                                ChatNotice(ChatNoticeKind.TURN_TIME_LIMIT, listOf(seconds.toString())),
                            )
                        }
                        else -> null
                    }
                if (stopReason != null) {
                    Log.w(TAG, stopReason.text)
                    stopTurn(message, stopReason, ledger)
                    outcome = stopReason.toOutcome()
                    break
                }
                val request =
                    LlmRequest(
                        model = modelName,
                        systemInstruction = AgentSystemInstruction.build(),
                        conversation = conversation.toList(),
                        toolSet = activeTools.toolSet,
                        options = options,
                        maxContextChars =
                            limits.contextCharsFor(profile.contextWindowHint, profile.contextBudgetTokens, profile.maxOutputTokens),
                    )
                (conversation.lastOrNull() as? ConversationItem.ToolResults)?.let {
                    trace.record(TraceEvents.toolResultsSubmitted(it.results.size))
                }
                trace.record(TraceEvents.llmRequestStarted(iteration = rounds))
                val requestStarted = turnClock.nowMillis()
                val response = if (streamResponses) llmProvider.chatStreamed(request) else llmProvider.chat(request)
                trace.recordResponse(response, turnClock.nowMillis() - requestStarted)
                payloadInspection.capture(trace.correlationId, rounds, request, response)

                when (
                    val handleResult =
                        handleLlmResponse(
                            response,
                            message,
                            ToolExecutionContext(
                                threadId = message.threadId,
                                activeTools = activeTools,
                                progressiveToolDisclosure = progressiveToolDisclosure,
                                limits = limits,
                                ledger = ledger,
                                policies = policies,
                                confirmationGate = confirmationGate,
                                alwaysAllowed = toolPolicyResolver::isAlwaysAllowed,
                                clock = turnClock,
                                onAwaitingConfirmation = { functionId, packageName ->
                                    setStatus(message.threadId, AgentStatus.AwaitingConfirmation(functionId, packageName))
                                },
                                onInvokingTool = { functionId, packageName ->
                                    setStatus(message.threadId, AgentStatus.InvokingTool(functionId, packageName))
                                },
                                trace = trace,
                            ),
                            capturedAttachments,
                            conversation,
                            tracker,
                        )
                ) {
                    is HandleResult.Continue -> Unit

                    is HandleResult.Stop -> {
                        outcome = handleResult.outcome
                        continueLoop = false
                    }

                    is HandleResult.Halt -> {
                        stopTurn(message, handleResult.reason, ledger)
                        outcome = handleResult.reason.toOutcome()
                        continueLoop = false
                    }
                }
            }
            // The cost of the turn is shown under its last message; a notice that ended the turn already carries it.
            val last = tracker.lastAssistantMessageId
            if (!tracker.statsWritten && last != null) {
                updateMessageUseCase(last, UpdateMessageParams(stats = statsOf(thread.threadId, ledger)))
            }
            return outcome
        }

        private suspend fun TraceHandle.recordResponse(
            response: LlmResponse,
            durationMillis: Long,
        ) = when (response) {
            is LlmResponse.Success ->
                record(
                    TraceEvents.llmResponseReceived(
                        durationMillis,
                        response.transport,
                        response.finishReason,
                        response.usage,
                        response.turn.toolCalls.size,
                    ),
                )
            is LlmResponse.Failure -> record(TraceEvents.llmRequestFailed(durationMillis, response.transport, response.error))
        }

        /** Ends the turn with a message that lists only what the ledger recorded, so it never overstates what happened. */
        private suspend fun stopTurn(
            message: MessageEntity,
            reason: StopReason,
            ledger: TurnLedger,
        ) {
            val summary = ledger.summary()
            val text = if (summary.isEmpty()) reason.text else "${reason.text}\nWhat the tool calls did:\n$summary"
            completeMessageWithError(message.messageId, message.threadId, text, reason.notice, statsOf(message.threadId, ledger))
            trackers[message.threadId]?.statsWritten = true
            setStatus(message.threadId, AgentStatus.Idle)
        }

        /** Why the agent ended a turn, in English for older readers and as a notice for the chat. */
        private class StopReason(val text: String, val notice: ChatNotice) {
            fun toOutcome(): RunOutcome =
                when (notice.kind) {
                    ChatNoticeKind.MODEL_ROUND_LIMIT, ChatNoticeKind.TURN_TIME_LIMIT ->
                        RunOutcome(RunStatus.STOPPED_LIMIT, DiagnosticErrorCategory.TURN_LIMIT)
                    ChatNoticeKind.ALL_CALLS_REFUSED -> RunOutcome(RunStatus.ALL_CALLS_REFUSED)
                    ChatNoticeKind.OUTPUT_TRUNCATED -> RunOutcome(RunStatus.FAILED, DiagnosticErrorCategory.OUTPUT_TRUNCATED)
                    else -> RunOutcome(RunStatus.FAILED, DiagnosticErrorCategory.UNEXPECTED)
                }
        }

        private sealed class HandleResult {
            object Continue : HandleResult()

            data class Stop(val outcome: RunOutcome = RunOutcome(RunStatus.SUCCEEDED)) : HandleResult()

            /** Stops the turn because a safeguard tripped; [reason] is shown to the user. */
            data class Halt(val reason: StopReason) : HandleResult()
        }

        private suspend fun handleLlmResponse(
            response: LlmResponse,
            message: MessageEntity,
            context: ToolExecutionContext,
            capturedAttachments: MutableList<MessageAttachment>,
            conversation: MutableList<ConversationItem>,
            tracker: TurnTracker,
        ): HandleResult {
            return when (response) {
                is LlmResponse.Success -> {
                    tracker.usage.add(response.usage)
                    val turn = response.turn
                    manageConversationUseCase.append(message.threadId, listOf(turn))
                    conversation += turn
                    updateMessageUseCase(
                        message.messageId,
                        UpdateMessageParams(status = MessageProcessingStatus.PROCESSED),
                    )

                    val toolCalls = turn.toolCalls.map { it.toLlmResponsePart() }
                    val textParts = turn.parts.filterIsInstance<AssistantPart.Text>()

                    val textContent = textParts.joinToString("\n") { it.text }

                    if (toolCalls.isNotEmpty() && response.finishReason == FinishReason.LENGTH) {
                        return haltOnTruncatedCalls(message, turn, textContent, conversation, tracker)
                    }
                    if (toolCalls.isNotEmpty()) {
                        val batch =
                            toolCallExecutor.execute(toolCalls, context) { interrupted ->
                                persistToolResults(message.threadId, turn, interrupted, conversation)
                            }
                        persistToolResults(message.threadId, turn, batch.outputs, conversation)
                        val pendingIntent = batch.pendingIntent
                        if (pendingIntent != null) {
                            val pendingIntentId = UUID.randomUUID().toString()
                            savePendingIntentUseCase(pendingIntentId, pendingIntent)
                            tracker.lastAssistantMessageId =
                                sendMessageUseCase(
                                    threadId = message.threadId,
                                    role = MessageRole.ASSISTANT,
                                    textContent = textContent,
                                    processingStatus = MessageProcessingStatus.PROCESSED,
                                    pendingIntentId = pendingIntentId,
                                )
                            HandleResult.Stop(RunOutcome(RunStatus.HANDED_TO_USER))
                        } else {
                            if (textContent.isNotEmpty()) {
                                tracker.lastAssistantMessageId =
                                    sendMessageUseCase(
                                        threadId = message.threadId,
                                        role = MessageRole.ASSISTANT,
                                        textContent = textContent,
                                        processingStatus = MessageProcessingStatus.PROCESSED,
                                    )
                            }
                            if (!batch.invokedAppFunction) {
                                toolDiscoveryStatus(batch.exploredApps, batch.discoveredTools)?.let { setStatus(message.threadId, it) }
                            }
                            // The reply shows only the images of the latest turn that produced any, not the
                            // intermediate ones of an iterative flow (e.g. generate → inspect → generate again).
                            if (batch.attachments.isNotEmpty()) {
                                capturedAttachments.clear()
                                capturedAttachments += batch.attachments
                            }
                            if (context.ledger.endRound(batch.outputs.map { it.status })) {
                                val rounds = context.limits.maxConsecutiveRejectedRounds
                                HandleResult.Halt(
                                    StopReason(
                                        "Stopped because every tool call of the last $rounds rounds was refused.",
                                        ChatNotice(ChatNoticeKind.ALL_CALLS_REFUSED, listOf(rounds.toString())),
                                    ),
                                )
                            } else {
                                HandleResult.Continue
                            }
                        }
                    } else {
                        if (textContent.isNotEmpty() || capturedAttachments.isNotEmpty()) {
                            tracker.lastAssistantMessageId =
                                sendMessageUseCase(
                                    threadId = message.threadId,
                                    role = MessageRole.ASSISTANT,
                                    textContent = textContent,
                                    processingStatus = MessageProcessingStatus.PROCESSED,
                                    attachments = capturedAttachments,
                                )
                        }
                        context.trace.record(TraceEvents.finalResponseReceived())
                        HandleResult.Stop()
                    }
                }

                is LlmResponse.Failure -> {
                    Log.e(TAG, "LLM Error: ${response.error.message}")
                    completeMessageWithError(
                        message.messageId,
                        message.threadId,
                        response.error.message,
                        response.error.toNotice(),
                        statsOf(message.threadId, null),
                    )
                    tracker.statsWritten = true
                    setStatus(message.threadId, AgentStatus.Idle)
                    HandleResult.Stop(RunOutcome(RunStatus.FAILED, response.error.toDiagnosticCategory()))
                }
            }
        }

        /** A reply cut off at the output limit may hold half-written arguments, so none of its calls run; each is answered as not run. */
        private suspend fun haltOnTruncatedCalls(
            message: MessageEntity,
            turn: ConversationItem.AssistantTurn,
            textContent: String,
            conversation: MutableList<ConversationItem>,
            tracker: TurnTracker,
        ): HandleResult {
            val outputs =
                turn.toolCalls.map { call ->
                    ToolResultEnvelope.notExecuted(
                        functionId = call.functionId ?: call.wireName,
                        callId = call.callId,
                        reason = ToolFailureReason.TRUNCATED_OUTPUT,
                        message = "The reply was cut off by the output token limit before this call was complete, so it was not run.",
                        packageName = call.packageName,
                    )
                }
            persistToolResults(message.threadId, turn, outputs, conversation)
            if (textContent.isNotEmpty()) {
                tracker.lastAssistantMessageId =
                    sendMessageUseCase(
                        threadId = message.threadId,
                        role = MessageRole.ASSISTANT,
                        textContent = textContent,
                        processingStatus = MessageProcessingStatus.PROCESSED,
                    )
            }
            return HandleResult.Halt(
                StopReason(
                    "The reply was cut off by the output token limit while calling functions, so none of those calls ran.",
                    ChatNotice(ChatNoticeKind.OUTPUT_TRUNCATED),
                ),
            )
        }

        /** Saves the results of the calls that ran, so a later request doesn't claim they never produced one. */
        private suspend fun persistToolResults(
            threadId: String,
            turn: ConversationItem.AssistantTurn,
            outputs: List<ToolOutput>,
            conversation: MutableList<ConversationItem>,
        ) {
            if (outputs.isEmpty()) return
            val item = ConversationItem.ToolResults(outputs.toToolResults(turn.toolCalls))
            manageConversationUseCase.append(threadId, listOf(item))
            conversation += item
        }

        /**
         * Summarizes the tool discovery calls of one model turn into a status. Loading functions
         * (L2) takes precedence over exploring apps (L1) when both happen in the same turn.
         */
        private fun toolDiscoveryStatus(
            exploredApps: List<String>,
            discoveredTools: List<AppFunctionMetadata>,
        ): AgentStatus? {
            if (discoveredTools.isNotEmpty()) {
                return AgentStatus.PlanningWithFunctions(
                    packageNames = discoveredTools.map { it.packageName }.distinct(),
                    functionNames = discoveredTools.map { it.id.toShortFunctionName() }.distinct(),
                )
            }
            return exploredApps.distinct().takeIf { it.isNotEmpty() }?.let {
                AgentStatus.ExploringApps(it)
            }
        }

        private suspend fun completeMessageWithError(
            messageId: String,
            threadId: String,
            reason: String,
            notice: ChatNotice? = null,
            stats: TurnStats? = null,
        ) = completeMessage(messageId, threadId, reason, MessageProcessingStatus.FAILED, notice, stats)

        private suspend fun completeMessage(
            messageId: String,
            threadId: String,
            text: String,
            status: MessageProcessingStatus,
            notice: ChatNotice? = null,
            stats: TurnStats? = null,
        ) {
            updateMessageUseCase(
                messageId,
                UpdateMessageParams(status = MessageProcessingStatus.PROCESSED),
            )
            sendMessageUseCase(
                threadId = threadId,
                role = MessageRole.ASSISTANT,
                textContent = text,
                processingStatus = status,
                notice = notice,
                stats = stats,
            )
        }

        private companion object {
            const val TAG = "AgentOrchestrator"
            const val MILLIS_PER_SECOND = 1000L
            const val STOPPED_BY_USER = "Stopped."
        }
    }
