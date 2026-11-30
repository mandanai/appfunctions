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
 * A side-effecting call that was about to run or has run. A row left unfinished means the process
 * ended while the call may have been in flight, so its outcome is unknown. Only the latest row per
 * call id is kept.
 */
@Entity(
    tableName = "tool_executions",
    foreignKeys =
        [
            ForeignKey(
                entity = ThreadEntity::class,
                parentColumns = ["threadId"],
                childColumns = ["threadId"],
                onDelete = ForeignKey.CASCADE,
            ),
        ],
    indices = [Index(value = ["threadId", "callId"], unique = true)],
)
data class ToolExecutionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val threadId: String,
    val callId: String,
    val toolRef: String,
    val argumentsHash: String,
    val finished: Boolean,
    val startedAt: Long,
)
