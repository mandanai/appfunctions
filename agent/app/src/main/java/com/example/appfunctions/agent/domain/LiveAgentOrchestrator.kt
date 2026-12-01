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

import android.Manifest
import android.app.PendingIntent
import android.util.Log
import androidx.annotation.RequiresPermission
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.SettingsRepository
import com.example.appfunctions.agent.data.currentExposurePolicy
import com.example.appfunctions.agent.data.db.entities.MessageProcessingStatus
import com.example.appfunctions.agent.data.db.entities.MessageRole
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.domain.appfunction.GetAppFunctionsParams
import com.example.appfunctions.agent.domain.appfunction.GetAppFunctionsUseCase
import com.example.appfunctions.agent.domain.chat.ChatNotice
import com.example.appfunctions.agent.domain.chat.ChatNoticeKind
import com.example.appfunctions.agent.domain.chat.ManageThreadsUseCase
import com.example.appfunctions.agent.domain.chat.SendMessageUseCase
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticErrorCategory
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsRecorder
import com.example.appfunctions.agent.domain.diagnostics.RunKind
import com.example.appfunctions.agent.domain.diagnostics.RunOutcome
import com.example.appfunctions.agent.domain.diagnostics.RunStatus
import com.example.appfunctions.agent.domain.diagnostics.SchemaReason
import com.example.appfunctions.agent.domain.diagnostics.TraceEvents
import com.example.appfunctions.agent.domain.diagnostics.TraceHandle
import com.example.appfunctions.agent.domain.diagnostics.runProviderOf
import com.example.appfunctions.agent.domain.execution.ActiveTools
import com.example.appfunctions.agent.domain.execution.AgentLoopLimitsProvider
import com.example.appfunctions.agent.domain.execution.CallKey
import com.example.appfunctions.agent.domain.execution.ConfirmationGate
import com.example.appfunctions.agent.domain.execution.ToolCallExecutor
import com.example.appfunctions.agent.domain.execution.ToolExecutionContext
import com.example.appfunctions.agent.domain.execution.ToolFailureReason
import com.example.appfunctions.agent.domain.execution.ToolResultEnvelope
import com.example.appfunctions.agent.domain.execution.TurnClock
import com.example.appfunctions.agent.domain.execution.TurnLedger
import com.example.appfunctions.agent.domain.pendingintent.LaunchPendingIntentUseCase
import com.example.appfunctions.agent.domain.tools.BuildToolSetUseCase
import com.example.appfunctions.agent.domain.tools.ObserveToolPolicyResolverUseCase
import com.example.appfunctions.agent.domain.tools.ToolBudget
import com.example.appfunctions.agent.domain.tools.ToolNamingPolicy
import com.example.appfunctions.agent.domain.tools.ToolPriority
import com.example.appfunctions.agent.domain.tools.ToolSet
import com.example.appfunctions.agent.domain.tools.ToolSetOptions
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderResolution
import com.example.appfunctions.agent.llm.configuration.ProviderResolver
import com.example.appfunctions.agent.llm.configuration.ToolCallingSettings
import com.example.appfunctions.agent.llm.configuration.failureMessage
import com.example.appfunctions.agent.llm.core.ToolOutcome
import com.example.appfunctions.agent.llm.security.Redactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Provider-agnostic orchestrator for bidirectional live voice sessions, bridging realtime audio
 * capture/playback, transcript persistence, and Android AppFunction tool execution via
 * [LiveLlmProvider].
 */
@Singleton
class LiveAgentOrchestrator
    @Inject
    constructor(
        private val manageThreadsUseCase: ManageThreadsUseCase,
        private val llmProviderFactory: LlmProviderFactory,
        private val settingsRepository: SettingsRepository,
        private val providerResolver: ProviderResolver,
        private val getAppFunctionsUseCase: GetAppFunctionsUseCase,
        private val buildToolSetUseCase: BuildToolSetUseCase,
        private val toolCallExecutor: ToolCallExecutor,
        private val loopLimitsProvider: AgentLoopLimitsProvider,
        private val launchPendingIntentUseCase: LaunchPendingIntentUseCase,
        private val sendMessageUseCase: SendMessageUseCase,
        private val audioSessionFactory: LiveAudioSessionFactory,
        private val confirmationGate: ConfirmationGate,
        private val toolPolicyResolver: ObserveToolPolicyResolverUseCase,
        private val diagnosticsRecorder: DiagnosticsRecorder,
        private val turnClock: TurnClock,
    ) {
        private val sessionMutex = Mutex()

        /** Calls the person declined during the running session; a turn's ledger is new for each tool-call event, this is not. */
        private val declinedCalls = mutableSetOf<CallKey>()
        private val _activeSession = MutableStateFlow<ActiveLiveSession?>(null)

        /**
         * The currently active live voice session and its latest [LiveAgentStatus], or `null` when
         * no live session is running.
         */
        val activeSession: StateFlow<ActiveLiveSession?> = _activeSession.asStateFlow()

        /**
         * Returns a cold [Flow] that runs a bidirectional live voice session for [threadId] while
         * collected, emitting [LiveAgentStatus] updates bound to that session.
         *
         * - **Lifecycle**: Cancelling collection stops the session and runs `NonCancellable` audio
         *   hardware release and transcript flushing before releasing the session lock.
         * - **Single active session**: If another live session is currently active (or still
         *   releasing audio hardware), collection fails fast by emitting [LiveAgentStatus.Error]
         *   and completing immediately rather than queuing. To restart a session, callers should
         *   `cancelAndJoin()` the previous collection `Job` before collecting a new session.
         * - **Completion**: When the session ends on its own, a final [LiveAgentStatus.Ended] or
         *   [LiveAgentStatus.Error] is emitted before the flow completes. Hosts should treat
         *   completion or cancellation as idle.
         */
        @RequiresPermission(Manifest.permission.RECORD_AUDIO)
        fun runSession(
            threadId: String,
            targetPackageName: String? = null,
        ): Flow<LiveAgentStatus> =
            channelFlow {
                if (!sessionMutex.tryLock()) {
                    send(LiveAgentStatus.Error(ERROR_SESSION_ALREADY_ACTIVE))
                    return@channelFlow
                }
                val emitStatus: suspend (LiveAgentStatus) -> Unit = { status ->
                    _activeSession.value =
                        if (status is LiveAgentStatus.Ended) {
                            null
                        } else {
                            ActiveLiveSession(threadId = threadId, status = status)
                        }
                    send(status)
                }
                declinedCalls.clear()
                try {
                    runSessionLocked(
                        statusSink = emitStatus,
                        threadId = threadId,
                        targetPackageName = targetPackageName,
                    )
                } finally {
                    _activeSession.value = null
                    sessionMutex.unlock()
                }
            }.conflate()

        /** The profile a thread from before profiles existed falls back to; it is bound to it so later messages agree. */
        private suspend fun bindLegacyThread(thread: ThreadEntity): ProviderProfile? {
            val profile = providerResolver.profileFor(thread.llmModel.providerName) ?: return null
            manageThreadsUseCase.rebindThread(thread.threadId, profile, thread.llmModel)
            return profile
        }

        private suspend fun getVoiceName(provider: LlmProviderName): String {
            return when (provider) {
                LlmProviderName.GEMINI -> settingsRepository.geminiLiveVoice.first().apiName
                LlmProviderName.OPENAI_COMPATIBLE -> error("${provider.name} has no live voice")
            }
        }

        @RequiresPermission(Manifest.permission.RECORD_AUDIO)
        private suspend fun runSessionLocked(
            statusSink: suspend (LiveAgentStatus) -> Unit,
            threadId: String,
            targetPackageName: String?,
        ) {
            statusSink(LiveAgentStatus.Connecting)
            val trace = diagnosticsRecorder.begin(RunKind.LIVE, threadId, null)
            var outcome = RunOutcome(RunStatus.SUCCEEDED)
            var listening = false
            val userTranscriptBuilder = StringBuilder()
            val modelTranscriptBuilder = StringBuilder()
            val terminatedWithError = AtomicBoolean(false)
            var localAudioSession: LiveAudioSession? = null

            try {
                val thread = manageThreadsUseCase.getThread(threadId).first()
                if (thread == null) {
                    val errorMsg = "Thread not found: $threadId"
                    outcome = RunOutcome(RunStatus.FAILED, DiagnosticErrorCategory.CONFIGURATION)
                    terminatedWithError.set(true)
                    statusSink(LiveAgentStatus.Error(errorMsg))
                    return
                }

                val providerName = thread.llmModel.providerName
                val liveProvider = llmProviderFactory.getLiveProvider(providerName)
                if (liveProvider == null) {
                    val errorMsg = "Live voice is not available for ${providerName.displayName}"
                    outcome = RunOutcome(RunStatus.PROVIDER_UNAVAILABLE, DiagnosticErrorCategory.UNSUPPORTED)
                    terminatedWithError.set(true)
                    sendMessageUseCase(
                        threadId = threadId,
                        role = MessageRole.ASSISTANT,
                        textContent = errorMsg,
                        processingStatus = MessageProcessingStatus.FAILED,
                        notice = ChatNotice(ChatNoticeKind.LIVE_NOT_AVAILABLE, listOf(providerName.displayName)),
                    )
                    statusSink(LiveAgentStatus.Error(errorMsg))
                    return
                }
                val snapshot = thread.providerSnapshot ?: bindLegacyThread(thread)
                val resolution = snapshot?.let { providerResolver.resolve(it) }
                currentCoroutineContext().ensureActive()
                val configuration = (resolution as? ProviderResolution.Ready)?.configuration
                configuration?.let { trace.setProvider(runProviderOf(it, model = null, capabilities = null)) }
                val apiKey = configuration?.apiKey?.reveal()?.takeIf { it.isNotBlank() }
                if (apiKey == null) {
                    val errorMsg = resolution?.failureMessage ?: "${providerName.displayName} is not configured. Check its settings."
                    outcome = RunOutcome(RunStatus.PROVIDER_UNAVAILABLE, DiagnosticErrorCategory.CONFIGURATION)
                    terminatedWithError.set(true)
                    sendMessageUseCase(
                        threadId = threadId,
                        role = MessageRole.ASSISTANT,
                        textContent = errorMsg,
                        processingStatus = MessageProcessingStatus.FAILED,
                        notice =
                            if (resolution == null) {
                                ChatNotice(ChatNoticeKind.PROVIDER_NOT_CONFIGURED, listOf(providerName.displayName))
                            } else {
                                ChatNotice(ChatNoticeKind.PROVIDER_UNAVAILABLE, listOf(errorMsg))
                            },
                    )
                    statusSink(LiveAgentStatus.Error(errorMsg))
                    return
                }

                val targetPackageNames =
                    if (targetPackageName != null) {
                        setOf(targetPackageName)
                    } else {
                        null
                    }
                // Live sessions declare tools once during the initial connection setup handshake,
                // so full tool declarations are loaded upfront (progressiveToolDisclosure = false).
                val discoveryStarted = turnClock.nowMillis()
                val tools =
                    getAppFunctionsUseCase(
                        GetAppFunctionsParams(
                            targetPackageNames = targetPackageNames,
                            isEnabled = true,
                            isConnected = true,
                            includeInternalTools = true,
                            exposedOnly = true,
                        ),
                    ).first().values.flatten()
                trace.record(TraceEvents.discoveryCompleted(tools.size, turnClock.nowMillis() - discoveryStarted, progressive = false))
                // The setup declares every tool at once, so what doesn't fit the profile's budget is left out.
                val toolCalling = snapshot?.toolCalling ?: ToolCallingSettings()
                val toolSet =
                    buildToolSetUseCase.build(
                        tools,
                        ToolNamingPolicy.GEMINI,
                        ToolSetOptions(
                            exposure = settingsRepository.currentExposurePolicy(),
                            budget = ToolBudget(toolCalling.maxTools, toolCalling.maxToolMetadataChars),
                            priority = ToolPriority(targetPackageName, settingsRepository.pinnedApps.first()),
                            sizeOf = { declaration, _ -> liveProvider.toolDeclarationSize(declaration) },
                        ),
                    )
                trace.record(TraceEvents.toolSchemaGenerated(toolSet.registry.declarations.size, toolSet.cutByBudget, SchemaReason.INITIAL))
                currentCoroutineContext().ensureActive()

                val voiceName = getVoiceName(providerName)

                liveProvider.withSession(
                    apiKey = apiKey,
                    toolSet = toolSet,
                    voiceName = voiceName,
                ) { session ->
                    currentCoroutineContext().ensureActive()

                    val audioSession = audioSessionFactory.create(session.audioConfig)
                    localAudioSession = audioSession
                    audioSession.start()

                    currentCoroutineContext().ensureActive()
                    statusSink(LiveAgentStatus.Listening)
                    listening = true

                    coroutineScope {
                        val sendAudioJob =
                            launch {
                                audioSession.listenToRecording().collect { pcmBytes ->
                                    session.sendAudio(pcmBytes, audioSession.inputSampleRateHz)
                                }
                            }

                        try {
                            session.events.buffer(EVENT_BUFFER_CAPACITY).firstOrNull { event ->
                                if (!currentCoroutineContext().isActive) {
                                    true
                                } else {
                                    handleLiveEvent(
                                        event = event,
                                        statusSink = statusSink,
                                        session = session,
                                        threadId = threadId,
                                        toolSet = toolSet,
                                        trace = trace,
                                        audioSession = audioSession,
                                        userTranscriptBuilder = userTranscriptBuilder,
                                        modelTranscriptBuilder = modelTranscriptBuilder,
                                        terminatedWithError = terminatedWithError,
                                    )
                                    terminatedWithError.get() ||
                                        !currentCoroutineContext().isActive
                                }
                            }
                        } finally {
                            sendAudioJob.cancel()
                        }
                    }
                }

                if (!terminatedWithError.get()) {
                    currentCoroutineContext().ensureActive()
                    flushTranscripts(threadId, userTranscriptBuilder, modelTranscriptBuilder)
                    statusSink(LiveAgentStatus.Ended)
                }
            } catch (e: CancellationException) {
                // Closing the voice overlay cancels the session; once it was listening, that is how it normally ends.
                if (!listening) outcome = RunOutcome(RunStatus.CANCELLED, DiagnosticErrorCategory.CANCELLED)
                throw e
            } catch (e: Exception) {
                outcome = RunOutcome(RunStatus.FAILED, DiagnosticErrorCategory.UNEXPECTED)
                if (!currentCoroutineContext().isActive) {
                    currentCoroutineContext().ensureActive()
                }
                val safeMessage = Redactor.Default.redactText(e.message ?: "Connection failed")
                Log.e(TAG, "Live session error: $safeMessage (${e.javaClass.simpleName})")
                terminatedWithError.set(true)
                flushTranscripts(threadId, userTranscriptBuilder, modelTranscriptBuilder)
                val errorText = "Live session error: $safeMessage"
                try {
                    sendMessageUseCase(
                        threadId = threadId,
                        role = MessageRole.ASSISTANT,
                        textContent = errorText,
                        processingStatus = MessageProcessingStatus.FAILED,
                        notice = ChatNotice(ChatNoticeKind.LIVE_SESSION_ERROR, listOf(safeMessage)),
                    )
                } catch (sendError: CancellationException) {
                    throw sendError
                } catch (sendError: Exception) {
                    Log.w(TAG, "Failed to persist live session error message", sendError)
                }
                statusSink(LiveAgentStatus.Error(errorText))
            } finally {
                if (terminatedWithError.get() && outcome.status == RunStatus.SUCCEEDED) {
                    outcome = RunOutcome(RunStatus.FAILED, DiagnosticErrorCategory.UNEXPECTED)
                }
                trace.end(outcome.status, outcome.category)
                withContext(NonCancellable) {
                    try {
                        flushTranscripts(threadId, userTranscriptBuilder, modelTranscriptBuilder)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to flush remaining live transcripts", e)
                    }
                    localAudioSession?.release()
                    localAudioSession = null
                }
            }
        }

        private suspend fun handleLiveEvent(
            event: LiveLlmEvent,
            statusSink: suspend (LiveAgentStatus) -> Unit,
            session: LiveLlmSession,
            threadId: String,
            toolSet: ToolSet,
            trace: TraceHandle,
            audioSession: LiveAudioSession,
            userTranscriptBuilder: StringBuilder,
            modelTranscriptBuilder: StringBuilder,
            terminatedWithError: AtomicBoolean,
        ) {
            when (event) {
                LiveLlmEvent.Interrupted -> {
                    audioSession.stopAudio()
                    flushTranscript(threadId, MessageRole.ASSISTANT, modelTranscriptBuilder)
                }

                is LiveLlmEvent.InputTranscription -> {
                    userTranscriptBuilder.append(event.text)
                }

                is LiveLlmEvent.OutputTranscription -> {
                    // Flush user transcript before model response transcript starts.
                    flushTranscript(threadId, MessageRole.USER, userTranscriptBuilder)
                    modelTranscriptBuilder.append(event.text)
                }

                is LiveLlmEvent.AudioChunk -> {
                    audioSession.queueAudio(event.pcmBytes, event.sampleRateHz)
                }

                LiveLlmEvent.TurnComplete -> {
                    flushTranscripts(threadId, userTranscriptBuilder, modelTranscriptBuilder)
                }

                is LiveLlmEvent.ToolCallRequest -> {
                    flushTranscripts(threadId, userTranscriptBuilder, modelTranscriptBuilder)
                    if (event.calls.isNotEmpty()) {
                        audioSession.pauseRecording()
                        try {
                            val toolOutputs =
                                executeLiveToolCalls(
                                    statusSink = statusSink,
                                    threadId = threadId,
                                    toolCalls = event.calls,
                                    toolSet = toolSet,
                                    trace = trace,
                                ).map { output ->
                                    val call = event.calls.firstOrNull { it.callId == output.callId }
                                    output.copy(packageName = output.packageName ?: call?.packageName)
                                }
                            trace.record(TraceEvents.toolResultsSubmitted(toolOutputs.size))
                            session.sendToolResponses(toolOutputs)
                        } finally {
                            audioSession.resumeRecording()
                        }
                    }
                }

                is LiveLlmEvent.Error -> {
                    val safeMessage = Redactor.Default.redactText(event.message)
                    val causeType = event.cause?.javaClass?.simpleName.orEmpty()
                    if (!event.isFatal) {
                        Log.w(TAG, "Recoverable live provider error: $safeMessage $causeType")
                        return
                    }
                    Log.w(TAG, "Fatal live provider error: $safeMessage $causeType")
                    terminatedWithError.set(true)
                    audioSession.stopAudio()
                    flushTranscripts(threadId, userTranscriptBuilder, modelTranscriptBuilder)
                    val errorText = "Live session error: $safeMessage"
                    sendMessageUseCase(
                        threadId = threadId,
                        role = MessageRole.ASSISTANT,
                        textContent = errorText,
                        processingStatus = MessageProcessingStatus.FAILED,
                        notice = ChatNotice(ChatNoticeKind.LIVE_SESSION_ERROR, listOf(safeMessage)),
                    )
                    statusSink(LiveAgentStatus.Error(errorText))
                }
            }
        }

        /**
         * Runs the calls of one tool-call event the way the chat does, with one difference: a call that needs the
         * person's approval is not run, because a voice session has no place to ask. A pending intent is opened
         * at once and the session carries on.
         */
        private suspend fun executeLiveToolCalls(
            statusSink: suspend (LiveAgentStatus) -> Unit,
            threadId: String,
            toolCalls: List<LlmResponsePart.ToolCall>,
            toolSet: ToolSet,
            trace: TraceHandle,
        ): List<ToolOutput> {
            try {
                val limits = loopLimitsProvider.current()
                val batch =
                    toolCallExecutor.execute(
                        toolCalls,
                        ToolExecutionContext(
                            threadId = threadId,
                            activeTools = ActiveTools(toolSet, ToolSetOptions()),
                            progressiveToolDisclosure = false,
                            limits = limits,
                            ledger = TurnLedger(limits, denied = declinedCalls),
                            policies = toolPolicyResolver.current(),
                            confirmationGate = confirmationGate,
                            alwaysAllowed = toolPolicyResolver::isAlwaysAllowed,
                            onAwaitingConfirmation = { functionId, packageName ->
                                statusSink(LiveAgentStatus.AwaitingConfirmation(functionId, packageName))
                            },
                            stopsAfterPendingIntent = false,
                            onInvokingTool = { functionId, packageName ->
                                statusSink(LiveAgentStatus.InvokingTool(functionId, packageName))
                            },
                            clock = turnClock,
                            trace = trace,
                        ),
                    )
                val outputs = batch.outputs.toMutableList()
                for (action in batch.pendingIntents) {
                    val call = toolCalls.firstOrNull { it.callId == action.callId } ?: continue
                    val index = outputs.indexOfFirst { it.callId == call.callId }
                    outputs[index] = launchPendingIntent(threadId, call, action.intent)
                }
                if (batch.attachments.isNotEmpty()) {
                    sendMessageUseCase(
                        threadId = threadId,
                        role = MessageRole.ASSISTANT,
                        textContent = "",
                        processingStatus = MessageProcessingStatus.PROCESSED,
                        attachments = batch.attachments,
                    )
                }
                return outputs
            } finally {
                if (currentCoroutineContext().isActive) {
                    statusSink(LiveAgentStatus.Listening)
                }
            }
        }

        private suspend fun launchPendingIntent(
            threadId: String,
            toolCall: LlmResponsePart.ToolCall,
            pendingIntent: PendingIntent,
        ): ToolOutput {
            val shortName = toolCall.functionId.toShortFunctionName()
            val launchResult = launchPendingIntentUseCase(pendingIntent)
            if (launchResult.isSuccess) {
                sendMessageUseCase(
                    threadId = threadId,
                    role = MessageRole.ASSISTANT,
                    textContent = "Launched $shortName (${toolCall.packageName})",
                    processingStatus = MessageProcessingStatus.PROCESSED,
                    notice = ChatNotice(ChatNoticeKind.ACTION_LAUNCHED, listOf(shortName, toolCall.packageName)),
                )
                return ToolOutput(
                    functionId = toolCall.functionId,
                    callId = toolCall.callId,
                    result = PENDING_INTENT_LAUNCHED_RESULT,
                    status = ToolOutcome.UNCERTAIN,
                    reason = ToolFailureReason.AWAITING_USER,
                )
            }
            val reason = launchResult.exceptionOrNull()?.message ?: "PendingIntent canceled"
            sendMessageUseCase(
                threadId = threadId,
                role = MessageRole.ASSISTANT,
                textContent = "Failed to launch $shortName (${toolCall.packageName}): $reason",
                processingStatus = MessageProcessingStatus.FAILED,
                notice = ChatNotice(ChatNoticeKind.ACTION_LAUNCH_FAILED, listOf(shortName, toolCall.packageName, reason)),
            )
            return ToolResultEnvelope.output(
                functionId = toolCall.functionId,
                callId = toolCall.callId,
                status = ToolOutcome.FAILED,
                reason = ToolFailureReason.EXECUTION_ERROR,
                message = "Tool execution failed for ${toolCall.functionId}: $reason",
                packageName = toolCall.packageName,
            )
        }

        // TODO: Bridge voice turn transcripts into subsequent typed turns. BidiGenerateContent does
        // not return an Interactions API interactionId, so thread.latestInteractionId is not
        // updated here; follow-up typed messages currently lack server-side context from voice turns.
        private suspend fun flushTranscripts(
            threadId: String,
            userTranscriptBuilder: StringBuilder,
            modelTranscriptBuilder: StringBuilder,
        ) {
            flushTranscript(threadId, MessageRole.USER, userTranscriptBuilder)
            flushTranscript(threadId, MessageRole.ASSISTANT, modelTranscriptBuilder)
        }

        private suspend fun flushTranscript(
            threadId: String,
            role: MessageRole,
            builder: StringBuilder,
        ) {
            val text = builder.toString().trim()
            builder.clear()
            if (text.isNotEmpty()) {
                sendMessageUseCase(
                    threadId = threadId,
                    role = role,
                    textContent = text,
                    processingStatus = MessageProcessingStatus.PROCESSED,
                )
            }
        }

        companion object {
            private const val TAG = "LiveAgentOrchestrator"
            private const val EVENT_BUFFER_CAPACITY = 64
            internal const val ERROR_SESSION_ALREADY_ACTIVE = "Another live session is active"
            private const val PENDING_INTENT_LAUNCHED_RESULT =
                """{"pending_user_action":"The app's screen was opened for the user to finish the action. It is not completed yet."}"""
        }
    }
