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
import com.example.appfunctions.agent.domain.chat.SendMessageUseCase
import com.example.appfunctions.agent.domain.toShortFunctionName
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
    ) : ConfirmationGate {
        override suspend fun request(request: ConfirmationRequest): ConfirmationDecision {
            val confirmationId = UUID.randomUUID().toString()
            sendMessageUseCase(
                threadId = request.threadId,
                role = MessageRole.ASSISTANT,
                textContent = describe(request),
                processingStatus = MessageProcessingStatus.PROCESSED,
                confirmationId = confirmationId,
            )
            return withTimeoutOrNull(request.timeoutMillis) { confirmations.await(confirmationId, request) }
                ?: ConfirmationDecision.EXPIRED.also { confirmations.expire(confirmationId) }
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
