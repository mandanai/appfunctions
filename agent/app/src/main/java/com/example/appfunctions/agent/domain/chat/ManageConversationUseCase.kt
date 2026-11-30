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
import com.example.appfunctions.agent.data.ConversationRepository
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.db.entities.MessageProcessingStatus
import com.example.appfunctions.agent.data.db.entities.MessageRole
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.ProviderOrigin
import com.example.appfunctions.agent.llm.gemini.GEMINI_INTERACTION_ID_KEY
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject

/** Use case to read and extend a thread's provider-neutral transcript. */
class ManageConversationUseCase
    @Inject
    constructor(
        private val conversationRepository: ConversationRepository,
        private val chatRepository: ChatRepository,
    ) {
        /**
         * Returns the transcript of [thread]. A thread from before transcripts existed has none, so
         * it is seeded once from its processed chat messages, ending in an anchor for the Gemini
         * interaction it already has.
         */
        suspend fun load(thread: ThreadEntity): List<ConversationItem> {
            val items = conversationRepository.getItems(thread.threadId)
            val interactionId = thread.latestInteractionId
            if (items.isNotEmpty() || interactionId == null) return items

            val history =
                chatRepository.getMessagesForThread(thread.threadId).first()
                    .filter { it.processingStatus == MessageProcessingStatus.PROCESSED && it.textContent.isNotBlank() }
                    .map { message ->
                        when (message.role) {
                            MessageRole.USER -> ConversationItem.UserMessage(message.textContent)
                            MessageRole.ASSISTANT ->
                                ConversationItem.AssistantTurn(listOf(AssistantPart.Text(message.textContent)))
                        }
                    }
            val anchor =
                ConversationItem.AssistantTurn(
                    parts = emptyList(),
                    origin =
                        ProviderOrigin(
                            providerType = LlmProviderName.GEMINI,
                            model = thread.llmModel.modelName,
                            raw = buildJsonObject { put(GEMINI_INTERACTION_ID_KEY, interactionId) },
                        ),
                )
            val seeded = history + anchor
            conversationRepository.append(thread.threadId, seeded)
            return seeded
        }

        suspend fun append(
            threadId: String,
            items: List<ConversationItem>,
        ) = conversationRepository.append(threadId, items)
    }
