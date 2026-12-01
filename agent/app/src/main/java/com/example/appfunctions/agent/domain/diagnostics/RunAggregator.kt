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
package com.example.appfunctions.agent.domain.diagnostics

/** Folds the events of one run into the totals its summary shows, so the totals can never disagree with the timeline. */
class RunAggregator {
    var iterations = 0
        private set
    var toolCallCount = 0
        private set
    var promptTokens = 0
        private set
    var completionTokens = 0
        private set
    var totalTokens = 0
        private set
    var confirmationWaitMillis = 0L
        private set

    fun accept(event: TraceEvent) {
        when (event.type) {
            TraceEventType.LLM_REQUEST_STARTED -> iterations++
            TraceEventType.LLM_RESPONSE_RECEIVED -> {
                promptTokens += event.promptTokens ?: 0
                completionTokens += event.completionTokens ?: 0
                totalTokens += event.totalTokens ?: 0
            }
            TraceEventType.TOOL_CALL_VALIDATED, TraceEventType.TOOL_CALL_REJECTED -> toolCallCount++
            TraceEventType.CONFIRMATION_RESOLVED -> confirmationWaitMillis += event.durationMillis ?: 0
            else -> Unit
        }
    }

    fun activeDurationMillis(totalDurationMillis: Long): Long = (totalDurationMillis - confirmationWaitMillis).coerceAtLeast(0)
}
