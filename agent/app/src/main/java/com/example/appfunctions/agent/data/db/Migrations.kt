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

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Adds the confirmation a message asks the person to answer; existing messages have none. */
val MIGRATION_7_8 =
    object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `messages` ADD COLUMN `confirmationId` TEXT")
        }
    }

/**
 * Adds what the chat shows beyond a message's text: which notice the agent wrote (so it can be shown in the
 * person's language), how long a turn took and the tokens it used, and how a confirmation ended. Existing
 * messages keep null in every column and show as they always did.
 */
val MIGRATION_8_9 =
    object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `messages` ADD COLUMN `noticeKind` TEXT")
            db.execSQL("ALTER TABLE `messages` ADD COLUMN `noticeArgs` TEXT")
            db.execSQL("ALTER TABLE `messages` ADD COLUMN `durationMillis` INTEGER")
            db.execSQL("ALTER TABLE `messages` ADD COLUMN `promptTokens` INTEGER")
            db.execSQL("ALTER TABLE `messages` ADD COLUMN `completionTokens` INTEGER")
            db.execSQL("ALTER TABLE `messages` ADD COLUMN `totalTokens` INTEGER")
            db.execSQL("ALTER TABLE `messages` ADD COLUMN `confirmationDecision` TEXT")
        }
    }

/** Adds the journal of side-effecting calls; existing data is untouched and has no unfinished calls. */
val MIGRATION_6_7 =
    object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `tool_executions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`threadId` TEXT NOT NULL, `callId` TEXT NOT NULL, `toolRef` TEXT NOT NULL, " +
                    "`argumentsHash` TEXT NOT NULL, `finished` INTEGER NOT NULL, `startedAt` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`threadId`) REFERENCES `threads`(`threadId`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_tool_executions_threadId_callId` " +
                    "ON `tool_executions` (`threadId`, `callId`)",
            )
        }
    }

/** Adds the provider profile a thread was bound to; existing threads keep a null snapshot and are bound on their next message. */
val MIGRATION_5_6 =
    object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `threads` ADD COLUMN `providerSnapshot` TEXT")
        }
    }

/** Adds the per-thread conversation transcript; existing threads and messages are untouched. */
val MIGRATION_4_5 =
    object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `conversation_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`threadId` TEXT NOT NULL, `sequence` INTEGER NOT NULL, `payload` TEXT NOT NULL, " +
                    "`createdAt` INTEGER NOT NULL, FOREIGN KEY(`threadId`) REFERENCES `threads`(`threadId`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_conversation_items_threadId_sequence` " +
                    "ON `conversation_items` (`threadId`, `sequence`)",
            )
        }
    }
