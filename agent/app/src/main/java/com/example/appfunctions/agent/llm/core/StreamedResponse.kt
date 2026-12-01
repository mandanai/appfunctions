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
package com.example.appfunctions.agent.llm.core

import kotlinx.coroutines.flow.firstOrNull

/** Runs [request] as a stream and returns its final result; the deltas in between are not surfaced. */
suspend fun LlmProvider.chatStreamed(request: LlmRequest): LlmResponse =
    when (val last = stream(request).firstOrNull { it is LlmStreamEvent.Completed || it is LlmStreamEvent.Failed }) {
        is LlmStreamEvent.Completed -> last.response
        is LlmStreamEvent.Failed -> LlmResponse.Failure(last.error, last.transport)
        else -> LlmResponse.Failure(LlmError.MalformedResponse("The stream ended without a result"))
    }
