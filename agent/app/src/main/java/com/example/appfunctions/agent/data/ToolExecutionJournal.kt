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

/**
 * A durable record of which side-effecting calls started, so a call interrupted by a crash or a
 * cancellation is known to have had its outcome left open instead of being assumed not to have run.
 */
interface ToolExecutionJournal {
    /** Records that [callId] is about to run; this must succeed before the call is sent. */
    suspend fun markStarted(
        threadId: String,
        callId: String,
        ref: ToolRef,
        argumentsHash: String,
    )

    /** Records that the outcome of [callId] is now known and saved. */
    suspend fun markFinished(
        threadId: String,
        callId: String,
    )

    /** The calls of [threadId] that started and were never finished. */
    suspend fun unfinishedCallIds(threadId: String): Set<String>
}
