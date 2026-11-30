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

import com.example.appfunctions.agent.data.db.dao.ToolExecutionDao
import com.example.appfunctions.agent.data.db.entities.ToolExecutionEntity
import com.example.appfunctions.agent.domain.tools.ToolRef
import javax.inject.Inject
import javax.inject.Singleton

/** Room-backed implementation of [ToolExecutionJournal]. */
@Singleton
class RoomToolExecutionJournal
    @Inject
    constructor(
        private val dao: ToolExecutionDao,
    ) : ToolExecutionJournal {
        override suspend fun markStarted(
            threadId: String,
            callId: String,
            ref: ToolRef,
            argumentsHash: String,
        ) = dao.upsert(
            ToolExecutionEntity(
                threadId = threadId,
                callId = callId,
                toolRef = ref.key,
                argumentsHash = argumentsHash,
                finished = false,
                startedAt = System.currentTimeMillis(),
            ),
        )

        override suspend fun markFinished(
            threadId: String,
            callId: String,
        ) = dao.markFinished(threadId, callId)

        override suspend fun unfinishedCallIds(threadId: String): Set<String> = dao.unfinishedCallIds(threadId).toSet()
    }
