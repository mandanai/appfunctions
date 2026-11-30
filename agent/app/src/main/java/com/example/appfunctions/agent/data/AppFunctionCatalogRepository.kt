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

import android.util.Log
import androidx.appfunctions.AppFunctionManager
import androidx.appfunctions.AppFunctionName
import androidx.appfunctions.AppFunctionSearchSpec
import androidx.appfunctions.AppFunctionsChangeEvent
import androidx.appfunctions.metadata.AppFunctionMetadata
import com.example.appfunctions.agent.di.ApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * What the device offered at one moment. [generation] counts the snapshots taken, so a consumer can
 * tell a newer one apart; [fingerprints] tell which packages' functions differ between two of them.
 *
 * @property error The reason the last refresh failed, if it did; the functions are then the ones
 *   from before.
 */
data class CatalogSnapshot(
    val functions: List<AppFunctionMetadata>,
    val enabled: Map<AppFunctionName, Boolean>,
    val fingerprints: Map<String, Int>,
    val generation: Long,
    val refreshedAtMillis: Long,
    val error: String? = null,
    val isLoaded: Boolean = true,
) {
    /** A function whose state is unknown counts as disabled. */
    fun isEnabled(function: AppFunctionMetadata): Boolean = enabled[function.name] ?: false

    companion object {
        val UNLOADED =
            CatalogSnapshot(
                functions = emptyList(),
                enabled = emptyMap(),
                fingerprints = emptyMap(),
                generation = 0,
                refreshedAtMillis = 0,
                isLoaded = false,
            )
    }
}

/**
 * The AppFunctions installed on the device, read once and kept current: the platform reports which
 * packages' metadata or which functions' states changed, and only those are read again. Changes
 * that arrive together are applied together after a short quiet period.
 */
@Singleton
class AppFunctionCatalogRepository
    internal constructor(
        private val appFunctionManager: AppFunctionManager?,
        scope: CoroutineScope,
        private val quietPeriod: Duration,
        private val clock: () -> Long,
    ) {
        @Inject
        constructor(
            appFunctionManager: AppFunctionManager?,
            @ApplicationScope scope: CoroutineScope,
        ) : this(appFunctionManager, scope, QUIET_PERIOD, System::currentTimeMillis)

        private val pending = PendingChanges()
        private val wake = Channel<Unit>(Channel.CONFLATED)

        /** The latest snapshot; [CatalogSnapshot.UNLOADED] until the first read finishes. Starts reading when first collected. */
        val state: StateFlow<CatalogSnapshot> =
            flow { keepCurrent(this) }.stateIn(scope, SharingStarted.Lazily, CatalogSnapshot.UNLOADED)

        /** Snapshots once the first read has finished. */
        val snapshots: Flow<CatalogSnapshot> = state.filter { it.isLoaded }

        /** Reads everything again and returns when the new snapshot is in place. */
        suspend fun refresh() {
            val before = state.value.generation
            pending.markFull()
            wake.trySend(Unit)
            state.first { it.isLoaded && it.generation > before }
        }

        private suspend fun keepCurrent(out: FlowCollector<CatalogSnapshot>) =
            coroutineScope {
                launch(start = CoroutineStart.UNDISPATCHED) { observeChanges() }
                var snapshot = read(CatalogSnapshot.UNLOADED, PendingChanges.Batch(full = true))
                Log.d(
                    TAG,
                    "Initial read: ${snapshot.functions.size} functions in ${snapshot.fingerprints.size} packages, error=${snapshot.error}",
                )
                out.emit(snapshot)
                for (ignored in wake) {
                    delay(quietPeriod)
                    val batch = pending.drain()
                    if (batch.isEmpty) continue
                    snapshot = read(snapshot, batch)
                    Log.d(TAG, "Read: packages=${batch.packages} states=${batch.functionNames.size} gen=${snapshot.generation}")
                    out.emit(snapshot)
                }
            }

        private suspend fun observeChanges() {
            try {
                appFunctionManager?.observeAppFunctions()?.collect {
                    Log.d(TAG, "Change reported: $it")
                    pending.add(it)
                    wake.trySend(Unit)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "No longer observing AppFunction changes; refresh to update", e)
            }
        }

        private suspend fun read(
            previous: CatalogSnapshot,
            batch: PendingChanges.Batch,
        ): CatalogSnapshot {
            val manager = appFunctionManager
            val now = clock()
            val generation = previous.generation + 1
            if (manager == null) {
                return previous.copy(generation = generation, refreshedAtMillis = now, isLoaded = true)
            }
            return try {
                val byPackage = previous.functions.groupBy { it.packageName }.toMutableMap()
                val reread =
                    when {
                        batch.full -> manager.searchAppFunctions(AppFunctionSearchSpec()).also { byPackage.clear() }
                        batch.packages.isNotEmpty() ->
                            manager.searchAppFunctions(AppFunctionSearchSpec(packageNames = batch.packages)).also {
                                byPackage.keys.removeAll(batch.packages)
                            }
                        else -> emptyList()
                    }
                // The agent's own tools are classified by this package name, so an installed app can't claim it.
                reread.filterNot { it.packageName == AgentInternalTools.INTERNAL_TOOL_PACKAGE }
                    .groupBy { it.packageName }.forEach { (pkg, functions) -> byPackage[pkg] = functions }
                val functions = byPackage.toSortedMap().values.flatten()
                val present = functions.mapTo(mutableSetOf()) { it.name }
                val toRead =
                    when {
                        batch.full -> present
                        else -> reread.mapTo(mutableSetOf()) { it.name } + batch.functionNames.filter { it in present }
                    }
                val enabled = previous.enabled.filterKeys { it in present }.toMutableMap()
                if (toRead.isNotEmpty()) {
                    manager.getAppFunctionStates(toRead.toList()).forEach { enabled[it.functionName] = it.isEnabled }
                }
                CatalogSnapshot(
                    functions = functions,
                    enabled = enabled,
                    fingerprints = byPackage.toSortedMap().mapValues { it.value.hashCode() },
                    generation = generation,
                    refreshedAtMillis = now,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read AppFunctions", e)
                pending.restore(batch)
                previous.copy(
                    generation = generation,
                    refreshedAtMillis = now,
                    error = e.message ?: e::class.java.simpleName,
                    isLoaded = true,
                )
            }
        }

        /** Changes reported since the last read. */
        private class PendingChanges {
            class Batch(
                val full: Boolean = false,
                val packages: Set<String> = emptySet(),
                val functionNames: Set<AppFunctionName> = emptySet(),
            ) {
                val isEmpty: Boolean get() = !full && packages.isEmpty() && functionNames.isEmpty()
            }

            private var full = false
            private val packages = mutableSetOf<String>()
            private val functionNames = mutableSetOf<AppFunctionName>()

            @Synchronized
            fun add(event: AppFunctionsChangeEvent) {
                when (event) {
                    is AppFunctionsChangeEvent.MetadataChanged -> packages += event.changedPackageNames
                    is AppFunctionsChangeEvent.StatesChanged -> functionNames += event.changedFunctionNames
                    else -> full = true
                }
            }

            @Synchronized
            fun markFull() {
                full = true
            }

            @Synchronized
            fun restore(batch: Batch) {
                full = full || batch.full
                packages += batch.packages
                functionNames += batch.functionNames
            }

            @Synchronized
            fun drain(): Batch {
                val batch = Batch(full, packages.toSet(), functionNames.toSet())
                full = false
                packages.clear()
                functionNames.clear()
                return batch
            }
        }

        private companion object {
            const val TAG = "AppFunctionCatalog"
            val QUIET_PERIOD = 500.milliseconds
        }
    }
