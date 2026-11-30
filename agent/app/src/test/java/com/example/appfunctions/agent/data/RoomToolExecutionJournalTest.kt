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
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.domain.tools.ToolRef
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoomToolExecutionJournalTest {
    private lateinit var database: AppDatabase
    private lateinit var journal: RoomToolExecutionJournal
    private val ref = ToolRef("pkg", "pkg#send")

    @Before
    fun setup() {
        database =
            Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        journal = RoomToolExecutionJournal(database.toolExecutionDao())
        runBlocking {
            listOf("t1", "t2").forEach { database.chatDao().insertThread(ThreadEntity(it, 0L, LlmModel(LlmProviderName.GEMINI, "m"))) }
        }
    }

    @After
    fun teardown() {
        database.close()
    }

    @Test
    fun `a started call is unfinished until it is marked finished`() =
        runBlocking {
            journal.markStarted("t1", "c1", ref, "h")
            journal.markStarted("t1", "c2", ref, "h")
            journal.markFinished("t1", "c1")

            assertEquals(setOf("c2"), journal.unfinishedCallIds("t1"))
        }

    @Test
    fun `unfinished calls are per thread`() =
        runBlocking {
            journal.markStarted("t1", "c1", ref, "h")

            assertEquals(emptySet<String>(), journal.unfinishedCallIds("t2"))
        }

    @Test
    fun `a reused call id starts over as unfinished`() =
        runBlocking {
            journal.markStarted("t1", "c1", ref, "h")
            journal.markFinished("t1", "c1")
            journal.markStarted("t1", "c1", ref, "h2")

            assertEquals(setOf("c1"), journal.unfinishedCallIds("t1"))
        }

    @Test
    fun `deleting a thread removes its journal`() =
        runBlocking {
            journal.markStarted("t1", "c1", ref, "h")
            database.chatDao().deleteThread("t1")

            assertEquals(emptySet<String>(), journal.unfinishedCallIds("t1"))
        }
}
