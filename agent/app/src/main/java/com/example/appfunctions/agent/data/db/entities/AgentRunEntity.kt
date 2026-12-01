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

/**
 * One agent run and the totals of what it did. Holds codes and numbers only, never message text,
 * arguments or results; it goes with its thread, and old rows are pruned by age and by count.
 */
@Entity(
    tableName = "agent_runs",
    foreignKeys =
        [
            ForeignKey(
                entity = ThreadEntity::class,
                parentColumns = ["threadId"],
                childColumns = ["threadId"],
                onDelete = ForeignKey.CASCADE,
            ),
        ],
    indices = [Index(value = ["threadId"]), Index(value = ["startedAtEpochMillis"])],
)
data class AgentRunEntity(
    @PrimaryKey val correlationId: String,
    val threadId: String,
    val messageId: String?,
    val kind: String,
    val startedAtEpochMillis: Long,
    val providerType: String?,
    val modelId: String?,
    val endpoint: String?,
    /** Comma-separated capability names. */
    val capabilities: String,
    val status: String,
    val errorCategory: String?,
    val iterations: Int,
    val toolCallCount: Int,
    val totalDurationMillis: Long,
    val activeDurationMillis: Long,
    val promptTokens: Int,
    val completionTokens: Int,
    val totalTokens: Int,
    val eventsTruncated: Boolean,
)
