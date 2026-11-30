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
import androidx.appfunctions.AppFunctionState
import androidx.appfunctions.AppFunctionsChangeEvent
import androidx.appfunctions.metadata.AppFunctionMetadata
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class AppFunctionCatalogRepositoryTest {
    private val manager = mockk<AppFunctionManager>()
    private val events = MutableSharedFlow<AppFunctionsChangeEvent>(extraBufferCapacity = 16)
    private val searches = mutableListOf<Set<String>?>()
    private var catalog = mapOf<String, List<AppFunctionMetadata>>()
    private var enabled = mutableMapOf<AppFunctionName, Boolean>()
    private var failSearch = false

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.w(any<String>(), any<String>(), any()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
        every { manager.observeAppFunctions() } returns events
        coEvery { manager.searchAppFunctions(any()) } answers {
            val spec = firstArg<AppFunctionSearchSpec>()
            searches += spec.packageNames
            check(!failSearch) { "device unavailable" }
            catalog.filterKeys { spec.packageNames == null || it in spec.packageNames!! }.values.flatten()
        }
        coEvery { manager.getAppFunctionStates(any()) } answers {
            firstArg<List<AppFunctionName>>().map { state(it, enabled[it] ?: true) }
        }
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    private fun tool(
        pkg: String,
        id: String,
    ): AppFunctionMetadata =
        mockk<AppFunctionMetadata>(relaxed = true).apply {
            every { packageName } returns pkg
            every { this@apply.id } returns id
            every { name } returns AppFunctionName(pkg, id)
        }

    private fun state(
        name: AppFunctionName,
        isEnabled: Boolean,
    ) = mockk<AppFunctionState>().apply {
        every { functionName } returns name
        every { this@apply.isEnabled } returns isEnabled
    }

    /** Lets the catalog's quiet period pass; it runs in the background scope, which `advanceUntilIdle` leaves alone. */
    private fun TestScope.settle() {
        advanceTimeBy(1_000.milliseconds)
        runCurrent()
    }

    private fun TestScope.repository() = AppFunctionCatalogRepository(manager, backgroundScope, 500.milliseconds) { 42L }

    @Test
    fun firstRead_loadsEveryPackageAndItsStates() =
        runTest {
            val notes = tool("com.notes", "create")
            val chat = tool("com.chat", "send")
            catalog = mapOf("com.notes" to listOf(notes), "com.chat" to listOf(chat))
            enabled[chat.name] = false

            val snapshot = repository().snapshots.first()

            assertEquals(listOf(chat, notes), snapshot.functions)
            assertTrue(snapshot.isEnabled(notes))
            assertFalse(snapshot.isEnabled(chat))
            assertEquals(setOf("com.notes", "com.chat"), snapshot.fingerprints.keys)
            assertEquals(1L, snapshot.generation)
            assertEquals(42L, snapshot.refreshedAtMillis)
            assertNull(snapshot.error)
            assertEquals(listOf<Set<String>?>(null), searches)
        }

    @Test
    fun firstRead_ignoresAnAppThatClaimsTheAgentsReservedInternalPackage() =
        runTest {
            val notes = tool("com.notes", "create")
            val spoof = tool(AgentInternalTools.INTERNAL_TOOL_PACKAGE, "wipeEverything")
            catalog = mapOf("com.notes" to listOf(notes), AgentInternalTools.INTERNAL_TOOL_PACKAGE to listOf(spoof))

            val snapshot = repository().snapshots.first()

            assertEquals(listOf(notes), snapshot.functions)
            assertEquals(setOf("com.notes"), snapshot.fingerprints.keys)
        }

    @Test
    fun metadataChange_readsOnlyTheChangedPackages() =
        runTest {
            val notes = tool("com.notes", "create")
            val chat = tool("com.chat", "send")
            catalog = mapOf("com.notes" to listOf(notes), "com.chat" to listOf(chat))
            val repository = repository()
            val first = repository.snapshots.first()

            val updatedNotes = tool("com.notes", "create")
            catalog = mapOf("com.notes" to listOf(updatedNotes), "com.chat" to listOf(chat))
            events.emit(AppFunctionsChangeEvent.MetadataChanged(setOf("com.notes")))
            settle()
            val second = repository.state.value

            assertEquals(listOf<Set<String>?>(null, setOf("com.notes")), searches)
            assertEquals(listOf(chat, updatedNotes), second.functions)
            assertEquals(2L, second.generation)
            assertEquals(first.fingerprints["com.chat"], second.fingerprints["com.chat"])
            assertNotEquals(first.fingerprints["com.notes"], second.fingerprints["com.notes"])
        }

    @Test
    fun uninstalledPackage_disappearsWithItsStates() =
        runTest {
            val notes = tool("com.notes", "create")
            catalog = mapOf("com.notes" to listOf(notes))
            val repository = repository()
            repository.snapshots.first()

            catalog = emptyMap()
            events.emit(AppFunctionsChangeEvent.MetadataChanged(setOf("com.notes")))
            settle()

            val snapshot = repository.state.value
            assertTrue(snapshot.functions.isEmpty())
            assertTrue(snapshot.enabled.isEmpty())
            assertTrue(snapshot.fingerprints.isEmpty())
        }

    @Test
    fun stateChange_rereadsOnlyThoseStatesNotTheMetadata() =
        runTest {
            val notes = tool("com.notes", "create")
            val chat = tool("com.chat", "send")
            catalog = mapOf("com.notes" to listOf(notes), "com.chat" to listOf(chat))
            val repository = repository()
            repository.snapshots.first()

            enabled[notes.name] = false
            events.emit(AppFunctionsChangeEvent.StatesChanged(setOf(notes.name)))
            settle()

            val snapshot = repository.state.value
            assertFalse(snapshot.isEnabled(notes))
            assertTrue(snapshot.isEnabled(chat))
            assertEquals(1, searches.size)
            val notesName = notes.name
            coVerify(exactly = 1) { manager.getAppFunctionStates(listOf(notesName)) }
        }

    @Test
    fun changesTogether_areReadOnce() =
        runTest {
            catalog = mapOf("a" to listOf(tool("a", "f")), "b" to listOf(tool("b", "f")))
            val repository = repository()
            repository.snapshots.first()

            events.emit(AppFunctionsChangeEvent.MetadataChanged(setOf("a")))
            events.emit(AppFunctionsChangeEvent.MetadataChanged(setOf("b")))
            settle()

            assertEquals(listOf<Set<String>?>(null, setOf("a", "b")), searches)
            assertEquals(2L, repository.state.value.generation)
        }

    @Test
    fun refresh_readsEverythingAgainAndWaitsForIt() =
        runTest {
            catalog = mapOf("a" to listOf(tool("a", "f")))
            val repository = repository()
            repository.snapshots.first()
            val added = tool("b", "g")
            catalog = catalog + ("b" to listOf(added))

            launch { repository.refresh() }
            settle()

            assertEquals(listOf<Set<String>?>(null, null), searches)
            assertTrue(added in repository.state.value.functions)
            assertEquals(2L, repository.state.value.generation)
        }

    @Test
    fun failedRead_keepsTheLastSnapshotReportsTheErrorAndRetriesOnTheNextChange() =
        runTest {
            val notes = tool("com.notes", "create")
            catalog = mapOf("com.notes" to listOf(notes))
            val repository = repository()
            repository.snapshots.first()

            failSearch = true
            events.emit(AppFunctionsChangeEvent.MetadataChanged(setOf("com.notes")))
            settle()
            val failed = repository.state.value
            assertEquals(listOf(notes), failed.functions)
            assertNotNull(failed.error)

            failSearch = false
            events.emit(AppFunctionsChangeEvent.StatesChanged(setOf(notes.name)))
            settle()

            val recovered = repository.state.value
            assertNull(recovered.error)
            assertEquals(listOf<Set<String>?>(null, setOf("com.notes"), setOf("com.notes")), searches)
        }

    @Test
    fun withoutAnAppFunctionManager_theCatalogIsEmptyButLoaded() =
        runTest {
            val repository = AppFunctionCatalogRepository(null, backgroundScope, 500.milliseconds) { 42L }

            val snapshot = repository.snapshots.first()

            assertTrue(snapshot.isLoaded)
            assertTrue(snapshot.functions.isEmpty())
        }
}
