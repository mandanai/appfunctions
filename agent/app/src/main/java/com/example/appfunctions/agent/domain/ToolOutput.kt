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
package com.example.appfunctions.agent.domain

import com.example.appfunctions.agent.llm.core.ToolOutcome

/**
 * Represents the result of a tool execution to be sent back to the LLM.
 *
 * @property images Images the tool returned, for the model to see together with [result].
 * @property packageName The package of the function that ran, when known.
 * @property wireName The name the model called the function by, when known.
 * @property status Whether the call took effect; only [ToolOutcome.SUCCEEDED] confirms that it did.
 * @property reason A machine-readable code for any [status] other than success.
 * @property durationMillis How long running the call took, when it was run.
 */
data class ToolOutput(
    val functionId: String,
    val callId: String,
    val result: String,
    val images: List<ToolOutputImage> = emptyList(),
    val packageName: String? = null,
    val wireName: String? = null,
    val status: ToolOutcome = ToolOutcome.SUCCEEDED,
    val reason: String? = null,
    val durationMillis: Long? = null,
)

/**
 * An image returned by a tool.
 *
 * @property mimeType The MIME type of [data], e.g. `image/png`.
 * @property data The encoded image.
 */
class ToolOutputImage(
    val mimeType: String,
    val data: ByteArray,
) {
    override fun equals(other: Any?): Boolean = other is ToolOutputImage && mimeType == other.mimeType && data.contentEquals(other.data)

    override fun hashCode(): Int = 31 * mimeType.hashCode() + data.contentHashCode()

    override fun toString(): String = "ToolOutputImage(mimeType=$mimeType, size=${data.size})"
}
