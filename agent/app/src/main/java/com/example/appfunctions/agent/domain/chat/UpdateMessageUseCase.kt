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
package com.example.appfunctions.agent.domain.chat

import com.example.appfunctions.agent.data.ChatRepository
import com.example.appfunctions.agent.data.db.entities.MessageProcessingStatus
import com.example.appfunctions.agent.domain.execution.ConfirmationDecision
import javax.inject.Inject

/** Use case to update message state. */
class UpdateMessageUseCase
    @Inject
    constructor(private val chatRepository: ChatRepository) {
        /**
         * Executes the use case.
         *
         * @param messageId The ID of the message to update.
         * @param params The parameters to update.
         */
        suspend operator fun invoke(
            messageId: String,
            params: UpdateMessageParams,
        ) {
            params.status?.let { status -> chatRepository.updateMessageStatus(messageId, status) }
            params.stats?.let { stats ->
                chatRepository.updateMessageStats(
                    messageId,
                    stats.durationMillis,
                    stats.promptTokens,
                    stats.completionTokens,
                    stats.totalTokens,
                )
            }
        }

        /** Saves how the confirmation [confirmationId] ended, so its message still reads correctly after a restart. */
        suspend fun recordConfirmationDecision(
            confirmationId: String,
            decision: ConfirmationDecision,
        ) = chatRepository.updateConfirmationDecision(confirmationId, decision.name)
    }

/** Parameters for updating a message. */
data class UpdateMessageParams(
    val status: MessageProcessingStatus? = null,
    val stats: TurnStats? = null,
)
