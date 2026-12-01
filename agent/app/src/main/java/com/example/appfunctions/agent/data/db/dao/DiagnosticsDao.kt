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
import androidx.room.Update
import com.example.appfunctions.agent.data.db.entities.AgentRunEntity
import com.example.appfunctions.agent.data.db.entities.AgentTraceEventEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DiagnosticsDao {
    @Insert
    suspend fun insertRun(run: AgentRunEntity)

    @Update
    suspend fun updateRun(run: AgentRunEntity)

    @Insert
    suspend fun insertEvent(event: AgentTraceEventEntity)

    @Query("SELECT * FROM agent_runs ORDER BY startedAtEpochMillis DESC")
    fun observeRuns(): Flow<List<AgentRunEntity>>

    @Query("SELECT * FROM agent_runs WHERE correlationId = :correlationId")
    fun observeRun(correlationId: String): Flow<AgentRunEntity?>

    @Query("SELECT * FROM agent_trace_events WHERE correlationId = :correlationId ORDER BY seq")
    fun observeEvents(correlationId: String): Flow<List<AgentTraceEventEntity>>

    @Query("SELECT * FROM agent_runs ORDER BY startedAtEpochMillis DESC")
    suspend fun allRuns(): List<AgentRunEntity>

    @Query("SELECT * FROM agent_trace_events ORDER BY correlationId, seq")
    suspend fun allEvents(): List<AgentTraceEventEntity>

    @Query("SELECT COUNT(*) FROM agent_runs")
    suspend fun runCount(): Int

    @Query("SELECT COUNT(*) FROM agent_trace_events WHERE correlationId = :correlationId")
    suspend fun eventCount(correlationId: String): Int

    @Query("DELETE FROM agent_runs WHERE startedAtEpochMillis < :cutoffEpochMillis")
    suspend fun deleteRunsStartedBefore(cutoffEpochMillis: Long)

    @Query(
        "DELETE FROM agent_runs WHERE correlationId NOT IN " +
            "(SELECT correlationId FROM agent_runs ORDER BY startedAtEpochMillis DESC LIMIT :keep)",
    )
    suspend fun deleteRunsBeyond(keep: Int)

    @Query("DELETE FROM agent_runs")
    suspend fun deleteAllRuns()

    @Query("UPDATE agent_runs SET status = :to WHERE status = :from")
    suspend fun replaceStatus(
        from: String,
        to: String,
    )
}
