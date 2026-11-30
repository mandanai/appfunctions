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
package com.example.appfunctions.agent.data.db.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** One serialized `ConversationItem` of a thread's provider-neutral transcript. */
@Entity(
    tableName = "conversation_items",
    foreignKeys =
        [
            ForeignKey(
                entity = ThreadEntity::class,
                parentColumns = ["threadId"],
                childColumns = ["threadId"],
                onDelete = ForeignKey.CASCADE,
            ),
        ],
    indices = [Index(value = ["threadId", "sequence"], unique = true)],
)
data class ConversationItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val threadId: String,
    val sequence: Int,
    val payload: String,
    val createdAt: Long,
)
