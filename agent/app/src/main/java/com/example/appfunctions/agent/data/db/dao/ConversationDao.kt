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
package com.example.appfunctions.agent.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.example.appfunctions.agent.data.db.entities.ConversationItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
abstract class ConversationDao {
    @Query("SELECT * FROM conversation_items WHERE threadId = :threadId ORDER BY sequence ASC")
    abstract suspend fun getItems(threadId: String): List<ConversationItemEntity>

    @Query("SELECT * FROM conversation_items WHERE threadId = :threadId ORDER BY sequence ASC")
    abstract fun observeItems(threadId: String): Flow<List<ConversationItemEntity>>

    @Query("SELECT COALESCE(MAX(sequence), -1) FROM conversation_items WHERE threadId = :threadId")
    protected abstract suspend fun lastSequence(threadId: String): Int

    @Insert
    protected abstract suspend fun insert(items: List<ConversationItemEntity>)

    @Transaction
    open suspend fun append(
        threadId: String,
        payloads: List<String>,
        createdAt: Long,
    ) {
        val first = lastSequence(threadId) + 1
        insert(
            payloads.mapIndexed { offset, payload ->
                ConversationItemEntity(
                    threadId = threadId,
                    sequence = first + offset,
                    payload = payload,
                    createdAt = createdAt,
                )
            },
        )
    }
}
