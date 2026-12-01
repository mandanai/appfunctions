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
import com.example.appfunctions.agent.data.db.dao.DiagnosticsDao
import com.example.appfunctions.agent.data.db.entities.AgentRunEntity
import com.example.appfunctions.agent.di.ApplicationScope
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticErrorCategory
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsClock
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsRecorder
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsRepository
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsSettings
import com.example.appfunctions.agent.domain.diagnostics.RunAggregator
import com.example.appfunctions.agent.domain.diagnostics.RunKind
import com.example.appfunctions.agent.domain.diagnostics.RunProvider
import com.example.appfunctions.agent.domain.diagnostics.RunStatus
import com.example.appfunctions.agent.domain.diagnostics.TraceEvent
import com.example.appfunctions.agent.domain.diagnostics.TraceEvents
import com.example.appfunctions.agent.domain.diagnostics.TraceHandle
import com.example.appfunctions.agent.domain.execution.TurnClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Records runs into Room. A run is stored as it happens, so one that dies with the process is still
 * there, marked [RunStatus.INTERRUPTED] the next time the app starts. Retention is applied whenever a run
 * begins, so the tables stay within the person's limits without any background work.
 */
@Singleton
class RoomDiagnosticsRecorder
    @Inject
    constructor(
        private val dao: DiagnosticsDao,
        private val repository: DiagnosticsRepository,
        private val settings: SettingsRepository,
        private val turnClock: TurnClock,
        private val wallClock: DiagnosticsClock,
        @ApplicationScope scope: CoroutineScope,
    ) : DiagnosticsRecorder {
        private val cleanup = scope.launch { closeOrphanedRuns() }

        override suspend fun begin(
            kind: RunKind,
            threadId: String,
            messageId: String?,
        ): TraceHandle {
            val config = settings.diagnosticsSettings.first()
            if (!config.enabled) return TraceHandle.NONE
            cleanup.join()
            return try {
                val run = newRun(kind, threadId, messageId)
                dao.insertRun(run)
                repository.prune(config)
                RoomTraceHandle(dao, turnClock, turnClock.nowMillis(), run)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Diagnostics are not recording this run: ${e.javaClass.simpleName}")
                TraceHandle.NONE
            }
        }

        private fun newRun(
            kind: RunKind,
            threadId: String,
            messageId: String?,
        ) = AgentRunEntity(
            correlationId = UUID.randomUUID().toString(),
            threadId = threadId,
            messageId = messageId,
            kind = kind.name,
            startedAtEpochMillis = wallClock.nowEpochMillis(),
            providerType = null,
            modelId = null,
            endpoint = null,
            capabilities = "",
            status = RunStatus.IN_PROGRESS.name,
            errorCategory = null,
            iterations = 0,
            toolCallCount = 0,
            totalDurationMillis = 0,
            activeDurationMillis = 0,
            promptTokens = 0,
            completionTokens = 0,
            totalTokens = 0,
            eventsTruncated = false,
        )

        private suspend fun closeOrphanedRuns() {
            try {
                dao.replaceStatus(RunStatus.IN_PROGRESS.name, RunStatus.INTERRUPTED.name)
                repository.prune(settings.diagnosticsSettings.first())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Diagnostics cleanup failed: ${e.javaClass.simpleName}")
            }
        }

        private companion object {
            const val TAG = "RoomDiagnosticsRecorder"
        }
    }

private class RoomTraceHandle(
    private val dao: DiagnosticsDao,
    private val turnClock: TurnClock,
    private val startedAtMillis: Long,
    private var run: AgentRunEntity,
) : TraceHandle {
    override val correlationId: String = run.correlationId

    private val mutex = Mutex()
    private val aggregator = RunAggregator()
    private var seq = 0
    private var truncated = false
    private var ended = false

    override suspend fun setProvider(provider: RunProvider) =
        guarded {
            mutex.withLock {
                run =
                    run.copy(
                        providerType = provider.providerType,
                        modelId = provider.modelId,
                        endpoint = provider.endpoint,
                        capabilities = provider.capabilities.joinToString(","),
                    )
                dao.updateRun(run)
            }
        }

    override suspend fun record(event: TraceEvent) =
        guarded {
            mutex.withLock {
                if (!ended) append(event, force = false)
            }
        }

    override suspend fun end(
        status: RunStatus,
        category: DiagnosticErrorCategory?,
    ) = withContext(NonCancellable) {
        guarded {
            mutex.withLock {
                if (ended) return@withLock
                ended = true
                append(TraceEvents.runEnded(status, category), force = true)
                val total = elapsed()
                run =
                    run.copy(
                        status = status.name,
                        errorCategory = category?.name,
                        iterations = aggregator.iterations,
                        toolCallCount = aggregator.toolCallCount,
                        totalDurationMillis = total,
                        activeDurationMillis = aggregator.activeDurationMillis(total),
                        promptTokens = aggregator.promptTokens,
                        completionTokens = aggregator.completionTokens,
                        totalTokens = aggregator.totalTokens,
                        eventsTruncated = truncated,
                    )
                dao.updateRun(run)
            }
        }
    }

    private suspend fun append(
        event: TraceEvent,
        force: Boolean,
    ) {
        aggregator.accept(event)
        if (!force && seq >= MAX_EVENTS) {
            truncated = true
            return
        }
        dao.insertEvent(event.toEntity(correlationId, seq++, elapsed()))
    }

    private fun elapsed() = (turnClock.nowMillis() - startedAtMillis).coerceAtLeast(0)

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Diagnostics could not record a step: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "RoomTraceHandle"
        const val MAX_EVENTS = DiagnosticsSettings.MAX_EVENTS_PER_RUN
    }
}
