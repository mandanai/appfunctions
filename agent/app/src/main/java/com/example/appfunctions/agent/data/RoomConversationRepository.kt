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
package com.example.appfunctions.agent.data

import com.example.appfunctions.agent.data.db.dao.ConversationDao
import com.example.appfunctions.agent.llm.core.ConversationItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** Room-backed implementation of [ConversationRepository]. */
@Singleton
class RoomConversationRepository
    @Inject
    constructor(
        private val conversationDao: ConversationDao,
    ) : ConversationRepository {
        private val json =
            Json {
                classDiscriminator = "kind"
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        override fun observe(threadId: String): Flow<List<TimedConversationItem>> =
            conversationDao.observeItems(threadId).map { entities ->
                entities.map { TimedConversationItem(it.createdAt, json.decodeFromString<ConversationItem>(it.payload)) }
            }

        override suspend fun getItems(threadId: String): List<ConversationItem> =
            conversationDao.getItems(threadId).map { json.decodeFromString<ConversationItem>(it.payload) }

        override suspend fun append(
            threadId: String,
            items: List<ConversationItem>,
        ) {
            if (items.isEmpty()) return
            conversationDao.append(
                threadId = threadId,
                payloads = items.map { json.encodeToString<ConversationItem>(it) },
                createdAt = System.currentTimeMillis(),
            )
        }
    }
