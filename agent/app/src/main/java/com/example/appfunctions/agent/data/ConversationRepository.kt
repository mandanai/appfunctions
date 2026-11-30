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

import com.example.appfunctions.agent.llm.core.ConversationItem
import kotlinx.coroutines.flow.Flow

/** One item of a transcript and when it was written. */
data class TimedConversationItem(
    val createdAt: Long,
    val item: ConversationItem,
)

/** Persistence of each thread's provider-neutral transcript. */
interface ConversationRepository {
    /** The transcript of [threadId] in order, updated whenever an item is appended. */
    fun observe(threadId: String): Flow<List<TimedConversationItem>>

    /** Returns the transcript of [threadId] in order; empty for a thread that has none yet. */
    suspend fun getItems(threadId: String): List<ConversationItem>

    /** Appends [items] to the end of the transcript of [threadId]. */
    suspend fun append(
        threadId: String,
        items: List<ConversationItem>,
    )
}
