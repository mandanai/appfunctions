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

import android.content.Context
import android.util.Log
import com.example.appfunctions.agent.domain.tools.RiskCategory
import com.example.appfunctions.agent.domain.tools.ToolPolicy
import com.example.appfunctions.agent.domain.tools.ToolRef
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** The classifications the agent's developers ship with it; the person's own classifications win over these. */
fun interface BundledToolPolicySource {
    suspend fun policies(): Map<ToolRef, ToolPolicy>
}

/** Reads [ASSET] once. A missing or malformed file classifies nothing, so every function stays unknown. */
@Singleton
class AssetBundledToolPolicySource
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : BundledToolPolicySource {
        private val mutex = Mutex()
        private var cached: Map<ToolRef, ToolPolicy>? = null

        override suspend fun policies(): Map<ToolRef, ToolPolicy> =
            mutex.withLock {
                cached ?: withContext(Dispatchers.IO) { load() }.also { cached = it }
            }

        private fun load(): Map<ToolRef, ToolPolicy> =
            try {
                BundledToolPolicyParser.parse(context.assets.open(ASSET).bufferedReader().use { it.readText() })
            } catch (e: IOException) {
                Log.w(TAG, "No bundled tool classifications could be read", e)
                emptyMap()
            } catch (e: SerializationException) {
                Log.w(TAG, "The bundled tool classifications are malformed and were ignored", e)
                emptyMap()
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "The bundled tool classifications are malformed and were ignored", e)
                emptyMap()
            }

        companion object {
            const val ASSET = "tool_risk_policy.json"
            private const val TAG = "BundledToolPolicy"
        }
    }

object BundledToolPolicyParser {
    @Serializable
    private class BundledFile(
        val version: Int = 1,
        val functions: List<BundledEntry> = emptyList(),
    )

    @Serializable
    private class BundledEntry(
        @SerialName("package") val packageName: String = "",
        val function: String = "",
        val risk: String? = null,
        val parallelSafe: Boolean = false,
        val requiresConfirmation: Boolean = false,
        val idempotencyKeyParameter: String? = null,
        val note: String? = null,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Reads the classifications in [text]. An entry without a package or function is skipped, a risk this
     * build doesn't know counts as unknown, and the first entry for a function wins.
     *
     * @throws SerializationException when [text] isn't the expected JSON.
     */
    fun parse(text: String): Map<ToolRef, ToolPolicy> {
        val file = json.decodeFromString(BundledFile.serializer(), text)
        val result = LinkedHashMap<ToolRef, ToolPolicy>()
        for (entry in file.functions) {
            if (entry.packageName.isBlank() || entry.function.isBlank()) continue
            val ref = ToolRef(entry.packageName, entry.function)
            if (ref in result) continue
            val risk = RiskCategory.entries.firstOrNull { it.name == entry.risk } ?: RiskCategory.UNKNOWN
            result[ref] =
                ToolPolicy(
                    risk = risk,
                    parallelSafe = entry.parallelSafe && risk == RiskCategory.READ_ONLY,
                    requiresConfirmation = entry.requiresConfirmation,
                    idempotencyKeyParameter = entry.idempotencyKeyParameter?.takeIf { it.isNotBlank() },
                    note = entry.note?.takeIf { it.isNotBlank() },
                )
        }
        return result
    }
}
