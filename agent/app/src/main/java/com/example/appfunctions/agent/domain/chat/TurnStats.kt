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
package com.example.appfunctions.agent.domain.chat

import com.example.appfunctions.agent.llm.core.TokenUsage

/** What one turn of the agent cost, shown under its last message. Anything the provider didn't report stays null. */
data class TurnStats(
    val durationMillis: Long? = null,
    val promptTokens: Int? = null,
    val completionTokens: Int? = null,
    val totalTokens: Int? = null,
) {
    val hasTokens: Boolean get() = promptTokens != null || completionTokens != null || totalTokens != null
}

/** Adds up the token usage of the model calls of one turn; a count is only known if some call reported it. */
class TurnUsage {
    private var prompt: Int? = null
    private var completion: Int? = null
    private var total: Int? = null

    fun add(usage: TokenUsage?) {
        usage ?: return
        prompt = sum(prompt, usage.promptTokens)
        completion = sum(completion, usage.completionTokens)
        total = sum(total, usage.totalTokens)
    }

    fun toStats(durationMillis: Long?) = TurnStats(durationMillis, prompt, completion, total)

    private fun sum(
        so: Int?,
        next: Int?,
    ): Int? = if (next == null) so else (so ?: 0) + next
}
