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
package com.example.appfunctions.agent.domain.tools

/**
 * What a provider accepts as a function name. Generated aliases only ever use letters, digits and
 * underscores, so they are valid under every policy; [allowHyphen] matters when a recorded name is
 * replayed.
 */
data class ToolNamingPolicy(
    val maxLength: Int,
    val allowHyphen: Boolean,
) {
    init {
        require(maxLength >= MIN_LENGTH) { "A tool name limit under $MIN_LENGTH characters leaves no room for a hash" }
    }

    /** Replaces characters the provider rejects and keeps the trailing [maxLength] characters. */
    fun sanitize(name: String): String {
        val invalid = if (allowHyphen) INVALID_WITH_HYPHEN else INVALID
        return name.replace(invalid, "_").takeLast(maxLength)
    }

    companion object {
        const val MIN_LENGTH = 24

        val OPENAI_COMPATIBLE = ToolNamingPolicy(maxLength = 64, allowHyphen = true)
        val GEMINI = ToolNamingPolicy(maxLength = 128, allowHyphen = false)

        private val INVALID = Regex("[^a-zA-Z0-9_]")
        private val INVALID_WITH_HYPHEN = Regex("[^a-zA-Z0-9_-]")
    }
}
