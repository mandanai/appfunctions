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
package com.example.appfunctions.agent.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test
    fun migrate4To5_keepsExistingChatsAndAddsTheTranscriptTable() {
        helper.createDatabase(TEST_DB, 4).apply {
            execSQL("INSERT INTO threads (threadId, createdAt, llmModel, latestInteractionId) VALUES ('t1', 1, '{}', 'i1')")
            execSQL(
                "INSERT INTO messages (messageId, threadId, role, textContent, timestamp, processingStatus, attachments) " +
                    "VALUES ('m1', 't1', 'USER', 'hello', 1, 'PROCESSED', '[]')",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 5, true, MIGRATION_4_5)

        db.query("SELECT latestInteractionId FROM threads WHERE threadId = 't1'").use {
            it.moveToFirst()
            assertEquals("i1", it.getString(0))
        }
        db.query("SELECT COUNT(*) FROM messages").use {
            it.moveToFirst()
            assertEquals(1, it.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM conversation_items").use {
            it.moveToFirst()
            assertEquals(0, it.getInt(0))
        }
    }

    @Test
    fun migrate8To9_keepsMessagesAndAddsTheChatDetailColumns() {
        helper.createDatabase(TEST_DB, 8).apply {
            execSQL("INSERT INTO threads (threadId, createdAt, llmModel) VALUES ('t1', 1, '{}')")
            execSQL(
                "INSERT INTO messages (messageId, threadId, role, textContent, timestamp, processingStatus, attachments) " +
                    "VALUES ('m1', 't1', 'ASSISTANT', 'Stopped.', 1, 'PROCESSED', '[]')",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 9, true, MIGRATION_8_9)

        db.query("SELECT textContent, noticeKind, durationMillis, confirmationDecision FROM messages WHERE messageId = 'm1'").use {
            it.moveToFirst()
            assertEquals("Stopped.", it.getString(0))
            assertEquals(true, it.isNull(1))
            assertEquals(true, it.isNull(2))
            assertEquals(true, it.isNull(3))
        }
    }

    @Test
    fun migrate9To10_keepsChatsAndAddsTheDiagnosticsTables() {
        helper.createDatabase(TEST_DB, 9).apply {
            execSQL("INSERT INTO threads (threadId, createdAt, llmModel) VALUES ('t1', 1, '{}')")
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 10, true, MIGRATION_9_10)

        db.query("SELECT COUNT(*) FROM threads").use {
            it.moveToFirst()
            assertEquals(1, it.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM agent_runs").use {
            it.moveToFirst()
            assertEquals(0, it.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM agent_trace_events").use {
            it.moveToFirst()
            assertEquals(0, it.getInt(0))
        }
    }

    private companion object {
        const val TEST_DB = "migration-test"
    }
}
