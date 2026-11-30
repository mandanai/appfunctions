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

import com.example.appfunctions.agent.data.ConfirmationRepository
import com.example.appfunctions.agent.data.db.entities.MessageProcessingStatus
import com.example.appfunctions.agent.data.db.entities.MessageRole
import com.example.appfunctions.agent.domain.chat.ChatNotice
import com.example.appfunctions.agent.domain.chat.ChatNoticeKind
import com.example.appfunctions.agent.domain.chat.SendMessageUseCase
import com.example.appfunctions.agent.domain.chat.UpdateMessageUseCase
import com.example.appfunctions.agent.domain.toShortFunctionName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import javax.inject.Inject

/**
 * Asks the person and waits for their answer. The chat only gets a short record of the question: the
 * arguments and the rest of the request stay in [ConfirmationRepository], which the confirmation dialog reads.
 */
class ChatConfirmationGate
    @Inject
    constructor(
        private val sendMessageUseCase: SendMessageUseCase,
        private val confirmations: ConfirmationRepository,
        private val updateMessageUseCase: UpdateMessageUseCase,
    ) : ConfirmationGate {
        override suspend fun request(request: ConfirmationRequest): ConfirmationDecision {
            val confirmationId = UUID.randomUUID().toString()
            sendMessageUseCase(
                threadId = request.threadId,
                role = MessageRole.ASSISTANT,
                textContent = describe(request),
                processingStatus = MessageProcessingStatus.PROCESSED,
                confirmationId = confirmationId,
                notice = notice(request),
            )
            val decision =
                try {
                    withTimeoutOrNull(request.timeoutMillis) { confirmations.await(confirmationId, request) }
                        ?: ConfirmationDecision.EXPIRED.also { confirmations.expire(confirmationId) }
                } catch (e: CancellationException) {
                    // The turn was stopped while the question waited, so it can never be answered.
                    withContext(
                        NonCancellable,
                    ) { updateMessageUseCase.recordConfirmationDecision(confirmationId, ConfirmationDecision.EXPIRED) }
                    throw e
                }
            withContext(NonCancellable) { updateMessageUseCase.recordConfirmationDecision(confirmationId, decision) }
            return decision
        }

        private fun notice(request: ConfirmationRequest): ChatNotice {
            val args = listOf(request.ref.functionId.toShortFunctionName(), request.ref.packageName)
            return ChatNotice(
                when (request.reason) {
                    ConfirmationReason.POLICY -> ChatNoticeKind.CONFIRMATION_POLICY
                    ConfirmationReason.PREVIOUS_OUTCOME_UNKNOWN -> ChatNoticeKind.CONFIRMATION_REPEAT
                },
                args,
            )
        }

        private fun describe(request: ConfirmationRequest): String {
            val name = request.ref.functionId.toShortFunctionName()
            return when (request.reason) {
                ConfirmationReason.POLICY -> "Approval needed to run $name (${request.ref.packageName})."
                ConfirmationReason.PREVIOUS_OUTCOME_UNKNOWN ->
                    "An earlier $name (${request.ref.packageName}) call may or may not have gone through. Approval needed to run it again."
            }
        }
    }
