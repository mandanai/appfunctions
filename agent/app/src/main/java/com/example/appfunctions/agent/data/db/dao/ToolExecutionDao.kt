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
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.appfunctions.agent.data.db.entities.ToolExecutionEntity

@Dao
interface ToolExecutionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(execution: ToolExecutionEntity)

    @Query("UPDATE tool_executions SET finished = 1 WHERE threadId = :threadId AND callId = :callId")
    suspend fun markFinished(
        threadId: String,
        callId: String,
    )

    @Query("SELECT callId FROM tool_executions WHERE threadId = :threadId AND finished = 0")
    suspend fun unfinishedCallIds(threadId: String): List<String>
}
