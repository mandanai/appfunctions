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

import com.example.appfunctions.agent.domain.tools.ToolRef

class FakeToolExecutionJournal : ToolExecutionJournal {
    private val unfinished = mutableSetOf<Pair<String, String>>()

    /** Set to make [markStarted] fail, as a full or broken database would. */
    var failToStart: Exception? = null

    val startedCallIds: List<String> get() = started.toList()
    private val started = mutableListOf<String>()

    override suspend fun markStarted(
        threadId: String,
        callId: String,
        ref: ToolRef,
        argumentsHash: String,
    ) {
        failToStart?.let { throw it }
        unfinished += threadId to callId
        started += callId
    }

    override suspend fun markFinished(
        threadId: String,
        callId: String,
    ) {
        unfinished -= threadId to callId
    }

    override suspend fun unfinishedCallIds(threadId: String): Set<String> =
        unfinished.filter { it.first == threadId }.map { it.second }.toSet()
}
