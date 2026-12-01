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

/** One step of a run, in order of [seq]. See `TraceEvent` for what each column holds. */
@Entity(
    tableName = "agent_trace_events",
    foreignKeys =
        [
            ForeignKey(
                entity = AgentRunEntity::class,
                parentColumns = ["correlationId"],
                childColumns = ["correlationId"],
                onDelete = ForeignKey.CASCADE,
            ),
        ],
    indices = [Index(value = ["correlationId", "seq"])],
)
data class AgentTraceEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val correlationId: String,
    val seq: Int,
    val type: String,
    val elapsedMillis: Long,
    val durationMillis: Long?,
    val functionId: String?,
    val callId: String?,
    val httpStatus: Int?,
    val attempts: Int?,
    val count: Int?,
    val promptTokens: Int?,
    val completionTokens: Int?,
    val totalTokens: Int?,
    val status: String?,
    val reason: String?,
    val errorCategory: String?,
    val detail: String?,
)
