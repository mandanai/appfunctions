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

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.appfunctions.agent.data.db.AppDatabase
import com.example.appfunctions.agent.data.db.entities.AgentRunEntity
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticErrorCategory
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsClock
import com.example.appfunctions.agent.domain.diagnostics.DiagnosticsSettings
import com.example.appfunctions.agent.domain.diagnostics.RunKind
import com.example.appfunctions.agent.domain.diagnostics.RunProvider
import com.example.appfunctions.agent.domain.diagnostics.RunStatus
import com.example.appfunctions.agent.domain.diagnostics.TraceEvent
import com.example.appfunctions.agent.domain.diagnostics.TraceEventType
import com.example.appfunctions.agent.domain.diagnostics.TraceEvents
import com.example.appfunctions.agent.domain.diagnostics.TraceHandle
import com.example.appfunctions.agent.domain.execution.TurnClock
import com.example.appfunctions.agent.ui.screens.agentdemo.FakeSettingsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class RoomDiagnosticsRecorderTest {
    private class WallClock(var now: Long = START) : DiagnosticsClock() {
        override fun nowEpochMillis() = now
    }

    private class MonotonicClock(var now: Long = 0) : TurnClock() {
        override fun nowMillis() = now
    }

    private lateinit var database: AppDatabase
    private val settings = FakeSettingsRepository()
    private val wall = WallClock()
    private val mono = MonotonicClock()

    @Before
    fun setup() {
        database =
            Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        runBlocking { addThread("t1") }
    }

    @After
    fun teardown() {
        database.close()
    }

    private suspend fun addThread(id: String) = database.chatDao().insertThread(ThreadEntity(id, 0L, LlmModel(LlmProviderName.GEMINI, "m")))

    private fun recorder(): RoomDiagnosticsRecorder {
        val dao = database.diagnosticsDao()
        return RoomDiagnosticsRecorder(
            dao,
            RoomDiagnosticsRepository(dao, wall),
            settings,
            mono,
            wall,
            TestScope(UnconfinedTestDispatcher()),
        )
    }

    private fun repository() = RoomDiagnosticsRepository(database.diagnosticsDao(), wall)

    @Test
    fun `a run is stored with its events in order and its totals when it ends`() =
        runBlocking {
            val trace = recorder().begin(RunKind.CHAT, "t1", "m1")
            trace.setProvider(RunProvider("GEMINI", "gemini-x", "https://example.com/v1", listOf("STREAMING", "TOOL_CALLING")))
            trace.record(TraceEvents.messageReceived())
            mono.now = 40
            trace.record(TraceEvents.llmRequestStarted(1))
            trace.record(
                TraceEvent(
                    TraceEventType.LLM_RESPONSE_RECEIVED,
                    promptTokens = 10,
                    completionTokens = 5,
                    totalTokens = 15,
                    httpStatus = 200,
                    attempts = 1,
                ),
            )
            trace.record(TraceEvents.toolCallValidated("pkg#f", "c1"))
            trace.record(TraceEvents.confirmationResolved("CONFIRMED", waitMillis = 30))
            mono.now = 100
            trace.end(RunStatus.SUCCEEDED)

            val run = repository().allRuns().single()
            assertEquals(
                listOf(
                    TraceEventType.MESSAGE_RECEIVED,
                    TraceEventType.LLM_REQUEST_STARTED,
                    TraceEventType.LLM_RESPONSE_RECEIVED,
                    TraceEventType.TOOL_CALL_VALIDATED,
                    TraceEventType.CONFIRMATION_RESOLVED,
                    TraceEventType.RUN_ENDED,
                ),
                run.events.map { it.type },
            )
            assertEquals(40L, run.events[1].elapsedMillis)
            with(run.summary) {
                assertEquals(trace.correlationId, correlationId)
                assertEquals("m1", messageId)
                assertEquals(RunKind.CHAT, kind)
                assertEquals(RunStatus.SUCCEEDED, status)
                assertEquals("gemini-x", provider?.modelId)
                assertEquals(listOf("STREAMING", "TOOL_CALLING"), provider?.capabilities)
                assertEquals(1, iterations)
                assertEquals(1, toolCallCount)
                assertEquals(100L, totalDurationMillis)
                assertEquals(70L, activeDurationMillis)
                assertEquals(15, totalTokens)
                assertEquals(START, startedAtEpochMillis)
                assertFalse(eventsTruncated)
            }
        }

    @Test
    fun `a second end is ignored and later events are not stored`() =
        runBlocking {
            val trace = recorder().begin(RunKind.CHAT, "t1", null)

            trace.end(RunStatus.FAILED, DiagnosticErrorCategory.AUTHENTICATION)
            trace.end(RunStatus.SUCCEEDED)
            trace.record(TraceEvents.messageReceived())

            val run = repository().allRuns().single()
            assertEquals(RunStatus.FAILED, run.summary.status)
            assertEquals(DiagnosticErrorCategory.AUTHENTICATION, run.summary.errorCategory)
            assertEquals(listOf(TraceEventType.RUN_ENDED), run.events.map { it.type })
        }

    @Test
    fun `events beyond the cap are dropped but counted and the end is always kept`() =
        runBlocking {
            val trace = recorder().begin(RunKind.CHAT, "t1", null)
            val extra = 5

            repeat(DiagnosticsSettings.MAX_EVENTS_PER_RUN + extra) { trace.record(TraceEvents.llmRequestStarted(it + 1)) }
            trace.end(RunStatus.SUCCEEDED)

            val run = repository().allRuns().single()
            assertEquals(DiagnosticsSettings.MAX_EVENTS_PER_RUN + 1, run.events.size)
            assertEquals(TraceEventType.RUN_ENDED, run.events.last().type)
            assertTrue(run.summary.eventsTruncated)
            assertEquals(DiagnosticsSettings.MAX_EVENTS_PER_RUN + extra, run.summary.iterations)
        }

    @Test
    fun `only the newest runs within the cap are kept`() =
        runBlocking {
            settings.setDiagnosticsSettings(DiagnosticsSettings(maxRuns = DiagnosticsSettings.MIN_RUNS))
            val recorder = recorder()

            val ids =
                (1..DiagnosticsSettings.MIN_RUNS + 5).map {
                    wall.now += 1
                    recorder.begin(RunKind.CHAT, "t1", null).correlationId
                }

            val kept = repository().allRuns().map { it.summary.correlationId }
            assertEquals(DiagnosticsSettings.MIN_RUNS, kept.size)
            assertEquals(ids.takeLast(DiagnosticsSettings.MIN_RUNS).reversed(), kept)
        }

    @Test
    fun `runs older than the retention are dropped when the next run begins`() =
        runBlocking {
            settings.setDiagnosticsSettings(DiagnosticsSettings(retentionDays = 2))
            val recorder = recorder()
            val old = recorder.begin(RunKind.CHAT, "t1", null).correlationId
            wall.now += DAY_MILLIS + 1
            val recent = recorder.begin(RunKind.CHAT, "t1", null).correlationId
            assertEquals(setOf(old, recent), repository().allRuns().map { it.summary.correlationId }.toSet())

            wall.now += 2 * DAY_MILLIS + 1
            val newest = recorder.begin(RunKind.CHAT, "t1", null).correlationId

            assertEquals(listOf(newest), repository().allRuns().map { it.summary.correlationId })
        }

    @Test
    fun `nothing is recorded while diagnostics are off`() =
        runBlocking {
            settings.setDiagnosticsSettings(DiagnosticsSettings(enabled = false))

            val trace = recorder().begin(RunKind.CHAT, "t1", null)
            trace.record(TraceEvents.messageReceived())
            trace.end(RunStatus.SUCCEEDED)

            assertEquals(TraceHandle.NONE, trace)
            assertTrue(repository().allRuns().isEmpty())
        }

    @Test
    fun `a run for a thread that does not exist records nothing and does not fail`() =
        runBlocking {
            val trace = recorder().begin(RunKind.CHAT, "missing", null)

            trace.record(TraceEvents.messageReceived())
            trace.end(RunStatus.SUCCEEDED)

            assertEquals(TraceHandle.NONE, trace)
            assertTrue(repository().allRuns().isEmpty())
        }

    @Test
    fun `deleting a thread deletes its runs and their events`() =
        runBlocking {
            addThread("t2")
            val recorder = recorder()
            recorder.begin(RunKind.CHAT, "t1", null).also { it.record(TraceEvents.messageReceived()) }
            val kept = recorder.begin(RunKind.LIVE, "t2", null).also { it.record(TraceEvents.messageReceived()) }
            assertEquals(2, database.diagnosticsDao().runCount())

            database.chatDao().deleteThread("t1")

            assertEquals(listOf(kept.correlationId), repository().allRuns().map { it.summary.correlationId })
            assertEquals(1, database.diagnosticsDao().allEvents().size)
        }

    @Test
    fun `a run left in progress by a dead process is marked interrupted at startup`() =
        runBlocking {
            database.diagnosticsDao().insertRun(orphan())

            recorder()

            val status = repository().allRuns().single().summary.status
            assertEquals(RunStatus.INTERRUPTED, status)
        }

    @Test
    fun `free text and identifiers are redacted and cut before they are stored`() =
        runBlocking {
            val trace = recorder().begin(RunKind.CHAT, "t1", null)

            trace.record(
                TraceEvent(
                    TraceEventType.TOOL_CALL_REJECTED,
                    functionId = "f".repeat(500),
                    detail = "Authorization: Bearer abcdefghijklmnop " + "x".repeat(500),
                ),
            )
            trace.end(RunStatus.SUCCEEDED)

            val event = repository().allRuns().single().events.first()
            assertEquals(200, event.functionId?.length)
            assertTrue(event.detail.orEmpty().length <= 200)
            assertFalse(event.detail.orEmpty().contains("abcdefghijklmnop"))
        }

    @Test
    fun `observing a run follows its events and the list is newest first`() =
        runBlocking {
            val recorder = recorder()
            val first = recorder.begin(RunKind.CHAT, "t1", null)
            wall.now += 10
            val second = recorder.begin(RunKind.CHAT, "t1", null)
            second.record(TraceEvents.messageReceived())

            val list = repository().observeRuns().first()
            val detail = repository().observeRun(second.correlationId).first()

            assertEquals(listOf(second.correlationId, first.correlationId), list.map { it.correlationId })
            assertEquals(listOf(TraceEventType.MESSAGE_RECEIVED), detail?.events?.map { it.type })
            assertNotEquals(first.correlationId, second.correlationId)
        }

    @Test
    fun `clear removes every run`() =
        runBlocking {
            recorder().begin(RunKind.CHAT, "t1", null)

            repository().clear()

            assertTrue(repository().allRuns().isEmpty())
        }

    private fun orphan() =
        AgentRunEntity(
            correlationId = "orphan",
            threadId = "t1",
            messageId = null,
            kind = RunKind.CHAT.name,
            startedAtEpochMillis = START,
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

    private companion object {
        const val START = 1_000_000_000L
        const val DAY_MILLIS = 86_400_000L
    }
}
