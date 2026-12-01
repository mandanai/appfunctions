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

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Runs the migrations on a version 4 database built from the exported schema and compares the
 * result with the exported schema of each version, which is what Room validates at runtime.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationSchemaTest {
    private val schemaDir = File("schemas/com.example.appfunctions.agent.data.db.AppDatabase")
    private lateinit var helper: SupportSQLiteOpenHelper
    private lateinit var db: SupportSQLiteDatabase

    private fun database(version: Int): JsonObject =
        Json.parseToJsonElement(File(schemaDir, "$version.json").readText()).jsonObject["database"]!!.jsonObject

    private fun statements(version: Int): List<String> =
        database(version)["entities"]!!.jsonArray.flatMap { entity ->
            val table = entity.jsonObject["tableName"]!!.jsonPrimitive.content
            val indices = (entity.jsonObject["indices"] as? JsonArray).orEmpty().map { it.jsonObject["createSql"]!!.jsonPrimitive.content }
            (listOf(entity.jsonObject["createSql"]!!.jsonPrimitive.content) + indices).map { it.replace("\${TABLE_NAME}", table) }
        }

    @Before
    fun setUp() {
        helper =
            FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(ApplicationProvider.getApplicationContext<Context>())
                    .name(null)
                    .callback(
                        object : SupportSQLiteOpenHelper.Callback(4) {
                            override fun onCreate(db: SupportSQLiteDatabase) = statements(4).forEach(db::execSQL)

                            override fun onUpgrade(
                                db: SupportSQLiteDatabase,
                                oldVersion: Int,
                                newVersion: Int,
                            ) = Unit
                        },
                    )
                    .build(),
            )
        db = helper.writableDatabase
        db.execSQL("PRAGMA foreign_keys = ON")
    }

    @After
    fun tearDown() {
        helper.close()
    }

    private fun normalized(sql: String) = sql.replace("IF NOT EXISTS ", "").replace(Regex("\\s+"), " ").replace(" )", ")").trim()

    private fun schema(): Map<String, String> =
        db.query(
            "SELECT name, sql FROM sqlite_master WHERE sql IS NOT NULL " +
                "AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'room_%' AND name NOT LIKE 'android_%'",
        ).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getString(0), normalized(cursor.getString(1))) }
        }

    private fun expectedSchema(version: Int): Map<String, String> =
        statements(version).associate { sql ->
            val name = Regex("`([^`]+)`").find(sql.substringAfter("IF NOT EXISTS"))!!.groupValues[1]
            name to normalized(sql)
        }

    private fun count(table: String): Int =
        db.query("SELECT COUNT(*) FROM $table").use {
            it.moveToFirst()
            it.getInt(0)
        }

    @Test
    fun `the version 4 schema from the export is what the test starts from`() {
        assertEquals(expectedSchema(4), schema())
    }

    @Test
    fun `migrating 4 to 5 produces exactly the exported version 5 schema`() {
        MIGRATION_4_5.migrate(db)

        assertEquals(expectedSchema(5), schema())
    }

    @Test
    fun `migrating keeps threads and messages and the new table cascades with threads`() {
        db.execSQL(
            "INSERT INTO threads (threadId, createdAt, llmModel, latestInteractionId) VALUES ('t1', 1, '{}', 'i1'), ('t2', 2, '{}', NULL)",
        )
        db.execSQL(
            "INSERT INTO messages (messageId, threadId, role, textContent, timestamp, processingStatus, attachments) " +
                "VALUES ('m1', 't1', 'USER', 'hello', 1, 'PROCESSED', '[]')",
        )

        MIGRATION_4_5.migrate(db)

        assertEquals(2, count("threads"))
        assertEquals(1, count("messages"))
        assertEquals(0, count("conversation_items"))
        db.execSQL("INSERT INTO conversation_items (threadId, sequence, payload, createdAt) VALUES ('t1', 0, '{}', 1), ('t2', 0, '{}', 1)")
        db.execSQL("DELETE FROM threads WHERE threadId = 't1'")
        assertEquals(1, count("conversation_items"))
        assertEquals(0, count("messages"))
    }

    @Test
    fun `migrating 5 to 6 produces exactly the exported version 6 schema`() {
        MIGRATION_4_5.migrate(db)
        MIGRATION_5_6.migrate(db)

        assertEquals(expectedSchema(6), schema())
    }

    @Test
    fun `migrating 5 to 6 keeps every thread and leaves its snapshot empty`() {
        db.execSQL(
            "INSERT INTO threads (threadId, createdAt, llmModel, latestInteractionId) VALUES ('t1', 1, '{}', 'i1'), ('t2', 2, '{}', NULL)",
        )
        MIGRATION_4_5.migrate(db)
        db.execSQL("INSERT INTO conversation_items (threadId, sequence, payload, createdAt) VALUES ('t1', 0, '{}', 1)")

        MIGRATION_5_6.migrate(db)

        assertEquals(2, count("threads"))
        assertEquals(1, count("conversation_items"))
        assertEquals(2, count("threads WHERE providerSnapshot IS NULL"))
        db.query("SELECT latestInteractionId FROM threads WHERE threadId = 't1'").use {
            it.moveToFirst()
            assertEquals("i1", it.getString(0))
        }
    }

    @Test
    fun `a thread cannot have two items at the same position`() {
        MIGRATION_4_5.migrate(db)
        db.execSQL("INSERT INTO threads (threadId, createdAt, llmModel) VALUES ('t1', 1, '{}')")
        db.execSQL("INSERT INTO conversation_items (threadId, sequence, payload, createdAt) VALUES ('t1', 0, '{}', 1)")

        var failed = false
        try {
            db.execSQL("INSERT INTO conversation_items (threadId, sequence, payload, createdAt) VALUES ('t1', 0, '{}', 2)")
        } catch (e: android.database.sqlite.SQLiteConstraintException) {
            failed = true
        }

        assertEquals(true, failed)
    }

    @Test
    fun `migrating 6 to 7 produces exactly the exported version 7 schema`() {
        MIGRATION_4_5.migrate(db)
        MIGRATION_5_6.migrate(db)
        MIGRATION_6_7.migrate(db)

        assertEquals(expectedSchema(7), schema())
    }

    @Test
    fun `migrating 6 to 7 keeps data and the journal cascades with threads`() {
        db.execSQL("INSERT INTO threads (threadId, createdAt, llmModel) VALUES ('t1', 1, '{}'), ('t2', 2, '{}')")
        MIGRATION_4_5.migrate(db)
        MIGRATION_5_6.migrate(db)

        MIGRATION_6_7.migrate(db)

        assertEquals(2, count("threads"))
        assertEquals(0, count("tool_executions"))
        db.execSQL(
            "INSERT INTO tool_executions (threadId, callId, toolRef, argumentsHash, finished, startedAt) " +
                "VALUES ('t1', 'c1', 'p/f', 'h', 0, 1)",
        )
        db.execSQL("DELETE FROM threads WHERE threadId = 't1'")
        assertEquals(0, count("tool_executions"))
    }

    @Test
    fun `migrating 7 to 8 produces exactly the exported version 8 schema`() {
        MIGRATION_4_5.migrate(db)
        MIGRATION_5_6.migrate(db)
        MIGRATION_6_7.migrate(db)
        MIGRATION_7_8.migrate(db)

        assertEquals(expectedSchema(8), schema())
    }

    @Test
    fun `migrating 7 to 8 keeps messages and leaves them without a confirmation`() {
        db.execSQL("INSERT INTO threads (threadId, createdAt, llmModel) VALUES ('t1', 1, '{}')")
        db.execSQL(
            "INSERT INTO messages (messageId, threadId, role, textContent, timestamp, processingStatus, attachments) " +
                "VALUES ('m1', 't1', 'USER', 'hello', 1, 'PROCESSED', '[]')",
        )
        MIGRATION_4_5.migrate(db)
        MIGRATION_5_6.migrate(db)
        MIGRATION_6_7.migrate(db)

        MIGRATION_7_8.migrate(db)

        assertEquals(1, count("messages"))
        assertEquals(1, count("messages WHERE confirmationId IS NULL"))
    }

    private fun migrateTo8() {
        MIGRATION_4_5.migrate(db)
        MIGRATION_5_6.migrate(db)
        MIGRATION_6_7.migrate(db)
        MIGRATION_7_8.migrate(db)
    }

    @Test
    fun `migrating 8 to 9 produces exactly the exported version 9 schema`() {
        migrateTo8()
        MIGRATION_8_9.migrate(db)

        assertEquals(expectedSchema(9), schema())
    }

    @Test
    fun `migrating 8 to 9 keeps messages and leaves the new columns empty`() {
        db.execSQL("INSERT INTO threads (threadId, createdAt, llmModel) VALUES ('t1', 1, '{}')")
        db.execSQL(
            "INSERT INTO messages (messageId, threadId, role, textContent, timestamp, processingStatus, attachments) " +
                "VALUES ('m1', 't1', 'ASSISTANT', 'Stopped.', 1, 'PROCESSED', '[]')",
        )
        migrateTo8()

        MIGRATION_8_9.migrate(db)

        assertEquals(1, count("messages"))
        val emptyColumns =
            listOf("noticeKind", "noticeArgs", "durationMillis", "promptTokens", "completionTokens", "totalTokens", "confirmationDecision")
        emptyColumns.forEach { assertEquals(it, 1, count("messages WHERE $it IS NULL")) }
        db.query("SELECT textContent FROM messages WHERE messageId = 'm1'").use {
            it.moveToFirst()
            assertEquals("Stopped.", it.getString(0))
        }
    }

    private fun migrateTo9() {
        migrateTo8()
        MIGRATION_8_9.migrate(db)
    }

    @Test
    fun `migrating 9 to 10 produces exactly the exported version 10 schema`() {
        migrateTo9()
        MIGRATION_9_10.migrate(db)

        assertEquals(expectedSchema(10), schema())
    }

    @Test
    fun `migrating 9 to 10 keeps data and runs and their events cascade with threads`() {
        db.execSQL("INSERT INTO threads (threadId, createdAt, llmModel) VALUES ('t1', 1, '{}'), ('t2', 2, '{}')")
        db.execSQL(
            "INSERT INTO messages (messageId, threadId, role, textContent, timestamp, processingStatus, attachments) " +
                "VALUES ('m1', 't1', 'USER', 'hello', 1, 'PROCESSED', '[]')",
        )
        migrateTo9()

        MIGRATION_9_10.migrate(db)

        assertEquals(2, count("threads"))
        assertEquals(1, count("messages"))
        assertEquals(0, count("agent_runs"))
        db.execSQL(
            "INSERT INTO agent_runs (correlationId, threadId, kind, startedAtEpochMillis, capabilities, status, iterations, " +
                "toolCallCount, totalDurationMillis, activeDurationMillis, promptTokens, completionTokens, totalTokens, eventsTruncated) " +
                "VALUES ('r1', 't1', 'CHAT', 1, '', 'SUCCEEDED', 1, 0, 5, 5, 0, 0, 0, 0)",
        )
        db.execSQL(
            "INSERT INTO agent_trace_events (correlationId, seq, type, elapsedMillis) VALUES ('r1', 0, 'MESSAGE_RECEIVED', 0)",
        )
        assertEquals(1, count("agent_trace_events"))

        db.execSQL("DELETE FROM threads WHERE threadId = 't1'")

        assertEquals(0, count("agent_runs"))
        assertEquals(0, count("agent_trace_events"))
    }
}
