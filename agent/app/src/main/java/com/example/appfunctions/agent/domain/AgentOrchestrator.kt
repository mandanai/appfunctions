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

import android.app.PendingIntent
import android.util.Log
import androidx.appfunctions.metadata.AppFunctionMetadata
import com.example.appfunctions.agent.data.AgentInternalTools
import com.example.appfunctions.agent.data.SettingsRepository
import com.example.appfunctions.agent.data.ToolDiscoveryTools
import com.example.appfunctions.agent.data.currentExposurePolicy
import com.example.appfunctions.agent.data.db.entities.MessageAttachment
import com.example.appfunctions.agent.data.db.entities.MessageEntity
import com.example.appfunctions.agent.data.db.entities.MessageProcessingStatus
import com.example.appfunctions.agent.data.db.entities.MessageRole
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.domain.appfunction.AppFunctionExceptionFormatter
import com.example.appfunctions.agent.domain.appfunction.ConvertInputToAppFunctionDataUseCase
import com.example.appfunctions.agent.domain.appfunction.ExecuteAppFunctionResult
import com.example.appfunctions.agent.domain.appfunction.ExecuteAppFunctionUseCase
import com.example.appfunctions.agent.domain.appfunction.GetAppFunctionsParams
import com.example.appfunctions.agent.domain.appfunction.GetAppFunctionsUseCase
import com.example.appfunctions.agent.domain.appfunction.LoadResultImagesUseCase
import com.example.appfunctions.agent.domain.appfunction.ResolveRemoteFileToLocalUriUseCase
import com.example.appfunctions.agent.domain.appfunction.SkippedResultImage
import com.example.appfunctions.agent.domain.chat.ManageConversationUseCase
import com.example.appfunctions.agent.domain.chat.ManageThreadsUseCase
import com.example.appfunctions.agent.domain.chat.ObservePendingMessagesUseCase
import com.example.appfunctions.agent.domain.chat.SendMessageUseCase
import com.example.appfunctions.agent.domain.chat.UpdateMessageParams
import com.example.appfunctions.agent.domain.chat.UpdateMessageUseCase
import com.example.appfunctions.agent.domain.execution.ToolFailureReason
import com.example.appfunctions.agent.domain.execution.ToolResultEnvelope
import com.example.appfunctions.agent.domain.pendingintent.SavePendingIntentUseCase
import com.example.appfunctions.agent.domain.tools.BuildToolSetUseCase
import com.example.appfunctions.agent.domain.tools.ToolBudget
import com.example.appfunctions.agent.domain.tools.ToolKind
import com.example.appfunctions.agent.domain.tools.ToolPriority
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.domain.tools.ToolSet
import com.example.appfunctions.agent.domain.tools.ToolSetOptions
import com.example.appfunctions.agent.domain.tools.toToolRef
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderResolver
import com.example.appfunctions.agent.llm.configuration.toReasoningEffort
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.GenerationOptions
import com.example.appfunctions.agent.llm.core.GenerationParameter
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.core.LlmRequest
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.core.ToolOutcome
import com.example.appfunctions.agent.llm.core.chatStreamed
import com.example.appfunctions.agent.llm.core.isSupported
import com.example.appfunctions.agent.llm.mapping.toLlmResponsePart
import com.example.appfunctions.agent.llm.mapping.toToolResults
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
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
        private val resolveRemoteFileToLocalUriUseCase: ResolveRemoteFileToLocalUriUseCase,
        private val convertInputToAppFunctionDataUseCase: ConvertInputToAppFunctionDataUseCase,
        private val executeAppFunctionUseCase: ExecuteAppFunctionUseCase,
        private val loadResultImagesUseCase: LoadResultImagesUseCase,
        private val savePendingIntentUseCase: SavePendingIntentUseCase,
    ) {
        private val _status = MutableStateFlow<AgentStatus>(AgentStatus.Idle)

        /** The current status of the agent. */
        val status: StateFlow<AgentStatus> = _status.asStateFlow()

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
                        processMessage(message, thread)
                    }
                }
            }

        private suspend fun processMessage(
            message: MessageEntity,
            thread: ThreadEntity,
        ) {
            _status.value = AgentStatus.Thinking

            try {
                // The profile and settings the thread is bound to are read once here; a rebind, edit or
                // credential change made while this message runs applies from the next message.
                val snapshot = thread.providerSnapshot ?: bindLegacyThread(thread)
                if (snapshot == null) {
                    completeMessageWithError(
                        message.messageId,
                        message.threadId,
                        "${thread.llmModel.providerName.displayName} is not configured. Check its settings.",
                    )
                    _status.value = AgentStatus.Idle
                    return
                }
                val llmProvider =
                    when (val result = llmProviderFactory.getProvider(snapshot)) {
                        is ProviderResult.Ready -> result.provider
                        is ProviderResult.Unavailable -> {
                            completeMessageWithError(message.messageId, message.threadId, result.message)
                            _status.value = AgentStatus.Idle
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
                val toolOptions =
                    ToolSetOptions(
                        exposure = settingsRepository.currentExposurePolicy(),
                        strictSchemas = capabilities.strictToolSchemas.isSupported,
                        budget = ToolBudget(snapshot.toolCalling.maxTools, snapshot.toolCalling.maxToolMetadataChars),
                        priority = ToolPriority(targetPackage, settingsRepository.pinnedApps.first()),
                        sizeOf = { declaration, strict -> llmProvider.toolDeclarationSize(declaration, strict) },
                    )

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
                            ),
                        ).first().values.flatten()
                    } else {
                        emptyList()
                    }

                var toolSet = buildToolSetUseCase.build(loadFunctions(progressiveToolDisclosure), capabilities.toolNaming, toolOptions)
                // Too many functions to declare in full: let the model load the ones it needs instead.
                if (!progressiveToolDisclosure && targetPackage == null && toolSet.cutByBudget) {
                    progressiveToolDisclosure = true
                    toolSet =
                        buildToolSetUseCase.build(
                            loadFunctions(true),
                            capabilities.toolNaming,
                            toolOptions,
                        ).copy(disclosureFallback = true)
                }

                runInteractionLoop(
                    message = message,
                    thread = thread,
                    profile = snapshot,
                    llmProvider = llmProvider,
                    toolSet = toolSet,
                    toolOptions = toolOptions,
                    progressiveToolDisclosure = progressiveToolDisclosure,
                    initialInput = message.textContent,
                )

                _status.value = AgentStatus.Idle
            } catch (e: CancellationException) {
                _status.value = AgentStatus.Idle
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error processing message", e)
                completeMessageWithError(
                    message.messageId,
                    message.threadId,
                    e.message ?: "Unknown error occurred",
                )
                _status.value = AgentStatus.Idle
            }
        }

        /** Binds a thread from before profiles existed to the profile its provider type falls back to, and returns it. */
        private suspend fun bindLegacyThread(thread: ThreadEntity): ProviderProfile? {
            val profile = providerResolver.profileFor(thread.llmModel.providerName) ?: return null
            manageThreadsUseCase.rebindThread(thread.threadId, profile, thread.llmModel)
            return profile
        }

        private suspend fun runInteractionLoop(
            message: MessageEntity,
            thread: ThreadEntity,
            profile: ProviderProfile,
            llmProvider: LlmProvider,
            toolSet: ToolSet,
            toolOptions: ToolSetOptions,
            progressiveToolDisclosure: Boolean,
            initialInput: String,
        ) {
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
                _status.value = AgentStatus.CheckingCapabilities
            }

            var rounds = 0
            while (continueLoop) {
                if (++rounds > MAX_MODEL_ROUNDS) {
                    Log.w(TAG, "Stopping after $MAX_MODEL_ROUNDS model calls in one turn")
                    completeMessageWithError(
                        message.messageId,
                        message.threadId,
                        "Stopped after $MAX_MODEL_ROUNDS model calls without a final answer.",
                    )
                    _status.value = AgentStatus.Idle
                    break
                }
                val request =
                    LlmRequest(
                        model = modelName,
                        systemInstruction = AgentSystemInstruction.build(),
                        conversation = conversation.toList(),
                        toolSet = activeTools.toolSet,
                        options = options,
                    )
                val response = if (streamResponses) llmProvider.chatStreamed(request) else llmProvider.chat(request)

                when (
                    val handleResult =
                        handleLlmResponse(
                            response,
                            message,
                            activeTools,
                            progressiveToolDisclosure,
                            capturedAttachments,
                            conversation,
                        )
                ) {
                    is HandleResult.Continue -> Unit

                    is HandleResult.Stop -> {
                        continueLoop = false
                    }
                }
            }
        }

        private class ActiveTools(
            var toolSet: ToolSet,
            val options: ToolSetOptions,
        )

        private sealed class HandleResult {
            object Continue : HandleResult()

            object Stop : HandleResult()
        }

        private sealed class ExecuteToolCallsResult {
            data class Success(val toolOutputs: List<ToolOutput>) : ExecuteToolCallsResult()

            data class PendingIntentAction(
                val pendingIntentId: String,
                val pendingIntent: PendingIntent,
                val completed: List<ToolOutput>,
            ) : ExecuteToolCallsResult()
        }

        private suspend fun handleLlmResponse(
            response: LlmResponse,
            message: MessageEntity,
            activeTools: ActiveTools,
            progressiveToolDisclosure: Boolean,
            capturedAttachments: MutableList<MessageAttachment>,
            conversation: MutableList<ConversationItem>,
        ): HandleResult {
            return when (response) {
                is LlmResponse.Success -> {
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

                    if (toolCalls.isNotEmpty()) {
                        when (
                            val toolResult =
                                executeToolCalls(
                                    toolCalls,
                                    activeTools,
                                    progressiveToolDisclosure,
                                    message,
                                    capturedAttachments,
                                )
                        ) {
                            is ExecuteToolCallsResult.Success -> {
                                if (textContent.isNotEmpty()) {
                                    sendMessageUseCase(
                                        threadId = message.threadId,
                                        role = MessageRole.ASSISTANT,
                                        textContent = textContent,
                                        processingStatus = MessageProcessingStatus.PROCESSED,
                                    )
                                }
                                persistToolResults(message.threadId, turn, toolResult.toolOutputs, conversation)
                                HandleResult.Continue
                            }

                            is ExecuteToolCallsResult.PendingIntentAction -> {
                                persistToolResults(message.threadId, turn, toolResult.completed, conversation)
                                savePendingIntentUseCase(
                                    toolResult.pendingIntentId,
                                    toolResult.pendingIntent,
                                )
                                sendMessageUseCase(
                                    threadId = message.threadId,
                                    role = MessageRole.ASSISTANT,
                                    textContent = textContent,
                                    processingStatus = MessageProcessingStatus.PROCESSED,
                                    pendingIntentId = toolResult.pendingIntentId,
                                )
                                HandleResult.Stop
                            }
                        }
                    } else {
                        if (textContent.isNotEmpty() || capturedAttachments.isNotEmpty()) {
                            sendMessageUseCase(
                                threadId = message.threadId,
                                role = MessageRole.ASSISTANT,
                                textContent = textContent,
                                processingStatus = MessageProcessingStatus.PROCESSED,
                                attachments = capturedAttachments,
                            )
                        }
                        HandleResult.Stop
                    }
                }

                is LlmResponse.Failure -> {
                    Log.e(TAG, "LLM Error: ${response.error.message}")
                    completeMessageWithError(
                        message.messageId,
                        message.threadId,
                        response.error.message,
                    )
                    _status.value = AgentStatus.Idle
                    HandleResult.Stop
                }
            }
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

        private suspend fun executeToolCalls(
            toolCalls: List<LlmResponsePart>,
            activeTools: ActiveTools,
            progressiveToolDisclosure: Boolean,
            message: MessageEntity,
            capturedAttachments: MutableList<MessageAttachment>,
        ): ExecuteToolCallsResult {
            val results = mutableListOf<ToolOutput>()
            val attachments = mutableListOf<MessageAttachment>()
            val exploredApps = mutableListOf<String>()
            val discoveredTools = mutableListOf<AppFunctionMetadata>()
            var invokedAppFunction = false
            for ((index, part) in toolCalls.withIndex()) {
                val toolCall =
                    when (part) {
                        is LlmResponsePart.ToolCall -> part
                        is LlmResponsePart.UnknownToolCall -> {
                            results.add(unavailableFunctionOutput(part.name, part.callId, null, progressiveToolDisclosure))
                            continue
                        }
                        is LlmResponsePart.InvalidToolCallArguments -> {
                            results.add(
                                ToolResultEnvelope.output(
                                    functionId = part.name,
                                    callId = part.callId,
                                    status = ToolOutcome.REJECTED,
                                    reason = ToolFailureReason.INVALID_ARGUMENTS,
                                    message =
                                        "The arguments for '${part.name}' were rejected: ${part.reason}. " +
                                            "Call it again with its arguments as a JSON object.",
                                ),
                            )
                            continue
                        }
                        else -> continue
                    }

                val matchingTool =
                    activeTools.toolSet.registry
                        .declarationFor(ToolRef(toolCall.packageName, toolCall.functionId))
                        ?.source
                if (matchingTool == null) {
                    results.add(
                        unavailableFunctionOutput(toolCall.functionId, toolCall.callId, toolCall.packageName, progressiveToolDisclosure),
                    )
                    continue
                }

                if (matchingTool.isToolDiscoveryTool()) {
                    if (matchingTool.id == AgentInternalTools.EXPAND_TOOL_DESCRIPTION) {
                        (toolCall.arguments[ToolDiscoveryTools.PARAM_PACKAGE_NAME] as? String)
                            ?.let(exploredApps::add)
                    }
                } else {
                    invokedAppFunction = true
                    _status.value = AgentStatus.InvokingTool(toolCall.functionId, toolCall.packageName)
                }

                val inputs = toolCall.arguments.filterNotNullValues()
                val convertedLocalFileInput =
                    resolveRemoteFileToLocalUriUseCase(
                        parameters = matchingTool.parameters,
                        components = matchingTool.components,
                        inputs = inputs,
                    )
                val appFunctionDataResult =
                    convertInputToAppFunctionDataUseCase(
                        parameters = matchingTool.parameters,
                        components = matchingTool.components,
                        inputs = convertedLocalFileInput,
                    )
                if (appFunctionDataResult.isFailure) {
                    val exception = appFunctionDataResult.exceptionOrNull()
                    if (exception is CancellationException) {
                        throw exception
                    }
                    val errorMessage = "Failed to convert arguments for ${toolCall.functionId}: $exception"
                    if (exception != null) {
                        Log.w(TAG, errorMessage, exception)
                    }
                    results.add(
                        ToolResultEnvelope.output(
                            functionId = toolCall.functionId,
                            callId = toolCall.callId,
                            status = ToolOutcome.REJECTED,
                            reason = ToolFailureReason.INVALID_ARGUMENTS,
                            message = "$errorMessage. Fix the arguments and call it again.",
                            packageName = toolCall.packageName,
                        ),
                    )
                    continue
                }

                when (
                    val executionResult =
                        executeAppFunctionUseCase(
                            function = matchingTool,
                            parameters = appFunctionDataResult.getOrThrow(),
                            threadId = message.threadId,
                        )
                ) {
                    is ExecuteAppFunctionResult.Data -> {
                        val resultImages = loadResultImagesUseCase(matchingTool, executionResult)
                        results.add(
                            ToolOutput(
                                functionId = toolCall.functionId,
                                callId = toolCall.callId,
                                result = executionResult.formattedJson + resultImages.skipped.toNotes(),
                                images = resultImages.images,
                            ),
                        )
                        executionResult.toAttachment()?.let(attachments::add)
                    }

                    is ExecuteAppFunctionResult.ToolsDiscovered -> {
                        activeTools.toolSet = buildToolSetUseCase.append(activeTools.toolSet, executionResult.tools, activeTools.options)
                        val declared = executionResult.tools.filter { activeTools.toolSet.registry.declarationFor(it.toToolRef()) != null }
                        val leftOut = executionResult.tools.filter { it !in declared }
                        results.add(
                            ToolOutput(
                                functionId = toolCall.functionId,
                                callId = toolCall.callId,
                                result = ToolDiscoveryTools.withBudgetShortfall(executionResult.formattedJson, leftOut.map { it.id }),
                            ),
                        )
                        discoveredTools.addAll(declared)
                    }

                    is ExecuteAppFunctionResult.PendingIntentAction -> {
                        results.add(
                            ToolOutput(
                                functionId = toolCall.functionId,
                                callId = toolCall.callId,
                                result =
                                    buildJsonObject {
                                        put(
                                            "pending_user_action",
                                            "The app returned an action for the user to complete. It has not been completed yet.",
                                        )
                                    }.toString(),
                            ),
                        )
                        results +=
                            notExecutedAfter(
                                toolCalls,
                                index,
                                ToolFailureReason.TURN_HANDED_TO_USER,
                                "The turn was handed to the user to complete an action, so this call did not run.",
                            )
                        return ExecuteToolCallsResult.PendingIntentAction(
                            pendingIntentId = UUID.randomUUID().toString(),
                            pendingIntent = executionResult.pendingIntent,
                            completed = results.toList(),
                        )
                    }

                    is ExecuteAppFunctionResult.Error -> {
                        val exception = executionResult.exception
                        if (exception is CancellationException) {
                            throw exception
                        }
                        val appFunctionException =
                            AppFunctionExceptionFormatter.getAppFunctionException(exception)
                        if (appFunctionException != null) {
                            results.add(
                                ToolOutput(
                                    functionId = toolCall.functionId,
                                    callId = toolCall.callId,
                                    result =
                                        AppFunctionExceptionFormatter.format(
                                            appFunctionException,
                                            toolCall.functionId,
                                        ),
                                    status = ToolOutcome.FAILED,
                                    reason = ToolFailureReason.EXECUTION_ERROR,
                                ),
                            )
                        } else {
                            val errorMessage = "Tool execution failed for ${toolCall.functionId}: ${exception.message}"
                            Log.e(TAG, errorMessage, exception)
                            results.add(
                                ToolResultEnvelope.output(
                                    functionId = toolCall.functionId,
                                    callId = toolCall.callId,
                                    status = ToolOutcome.FAILED,
                                    reason = ToolFailureReason.EXECUTION_ERROR,
                                    message = errorMessage,
                                    packageName = toolCall.packageName,
                                ),
                            )
                        }
                    }
                }
            }
            if (!invokedAppFunction) {
                toolDiscoveryStatus(exploredApps, discoveredTools)?.let { _status.value = it }
            }
            // The reply shows only the images of the latest turn that produced any, not the
            // intermediate ones of an iterative flow (e.g. generate → inspect → generate again).
            if (attachments.isNotEmpty()) {
                capturedAttachments.clear()
                capturedAttachments += attachments
            }
            return ExecuteToolCallsResult.Success(results)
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

        /** A recoverable result for a call to a function that is not declared in this turn. */
        private fun unavailableFunctionOutput(
            name: String,
            callId: String,
            packageName: String?,
            progressiveToolDisclosure: Boolean,
        ): ToolOutput {
            val hint =
                if (progressiveToolDisclosure) {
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

        /** One NOT_EXECUTED result for every call after [index], so each call of the message gets an answer. */
        private fun notExecutedAfter(
            toolCalls: List<LlmResponsePart>,
            index: Int,
            reason: String,
            message: String,
        ): List<ToolOutput> =
            toolCalls.drop(index + 1).mapNotNull { part ->
                when (part) {
                    is LlmResponsePart.ToolCall ->
                        ToolResultEnvelope.notExecuted(
                            part.functionId,
                            part.callId,
                            reason,
                            message,
                            part.packageName,
                        )
                    is LlmResponsePart.UnknownToolCall -> ToolResultEnvelope.notExecuted(part.name, part.callId, reason, message)
                    is LlmResponsePart.InvalidToolCallArguments -> ToolResultEnvelope.notExecuted(part.name, part.callId, reason, message)
                    else -> null
                }
            }

        private fun AppFunctionMetadata.isToolDiscoveryTool(): Boolean = AgentInternalTools.isToolDiscoveryTool(this)

        private suspend fun completeMessageWithError(
            messageId: String,
            threadId: String,
            reason: String,
        ) {
            updateMessageUseCase(
                messageId,
                UpdateMessageParams(status = MessageProcessingStatus.PROCESSED),
            )
            sendMessageUseCase(
                threadId = threadId,
                role = MessageRole.ASSISTANT,
                textContent = reason,
                processingStatus = MessageProcessingStatus.FAILED,
            )
        }

        /** Tells the model which returned images it doesn't get, so it doesn't assume it sees them. */
        private fun List<SkippedResultImage>.toNotes(): String =
            joinToString(separator = "") { skipped ->
                "\nImage ${skipped.uri ?: "in the result"} was not attached because ${skipped.reason}."
            }

        private companion object {
            const val TAG = "AgentOrchestrator"
            const val MAX_MODEL_ROUNDS = 25
        }
    }
