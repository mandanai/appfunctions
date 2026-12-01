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

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.example.appfunctions.agent.data.LlmModelConverter
import com.example.appfunctions.agent.data.db.dao.ChatDao
import com.example.appfunctions.agent.data.db.dao.ConversationDao
import com.example.appfunctions.agent.data.db.dao.DiagnosticsDao
import com.example.appfunctions.agent.data.db.dao.ToolExecutionDao
import com.example.appfunctions.agent.data.db.entities.AgentRunEntity
import com.example.appfunctions.agent.data.db.entities.AgentTraceEventEntity
import com.example.appfunctions.agent.data.db.entities.ConversationItemEntity
import com.example.appfunctions.agent.data.db.entities.MessageAttachmentConverter
import com.example.appfunctions.agent.data.db.entities.MessageEntity
import com.example.appfunctions.agent.data.db.entities.ProviderProfileConverter
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.data.db.entities.ToolExecutionEntity

@Database(
    entities =
        [
            ThreadEntity::class,
            MessageEntity::class,
            ConversationItemEntity::class,
            ToolExecutionEntity::class,
            AgentRunEntity::class,
            AgentTraceEventEntity::class,
        ],
    version = 10,
    exportSchema = true,
)
@TypeConverters(MessageAttachmentConverter::class, LlmModelConverter::class, ProviderProfileConverter::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao

    abstract fun conversationDao(): ConversationDao

    abstract fun toolExecutionDao(): ToolExecutionDao

    abstract fun diagnosticsDao(): DiagnosticsDao
}
