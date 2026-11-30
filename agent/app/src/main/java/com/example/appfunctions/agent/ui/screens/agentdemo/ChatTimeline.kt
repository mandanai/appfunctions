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
package com.example.appfunctions.agent.ui.screens.agentdemo

import com.example.appfunctions.agent.data.db.entities.MessageEntity
import com.example.appfunctions.agent.domain.chat.ToolCallRecord

/** One entry of the chat as shown: what was said, or a call the model made to a tool. */
sealed interface ChatItemUi {
    val time: Long
    val key: String

    data class Message(val message: MessageEntity) : ChatItemUi {
        override val time: Long get() = message.timestamp
        override val key: String get() = "m:${message.messageId}"
    }

    data class ToolCall(val record: ToolCallRecord) : ChatItemUi {
        override val time: Long get() = record.requestedAt
        override val key: String get() = "t:${record.callId}"
    }
}

/** The messages and the tool calls of a thread in the order they happened; at the same moment, what was said comes first. */
fun buildTimeline(
    messages: List<MessageEntity>,
    toolCalls: List<ToolCallRecord>,
): List<ChatItemUi> =
    (messages.map { ChatItemUi.Message(it) } + toolCalls.map { ChatItemUi.ToolCall(it) })
        .sortedWith(compareBy<ChatItemUi> { it.time }.thenBy { if (it is ChatItemUi.Message) 0 else 1 })

/** The expression that finds an @mention of one of [labels]; a mention ends at the first letter, digit or underscore that doesn't belong to it. */
fun mentionRegex(labels: List<String>): Regex? =
    labels.takeIf {
        it.isNotEmpty()
    }?.let { Regex("@(${it.joinToString("|") { label -> Regex.escape(label) }})(?![\\p{L}\\p{N}_])", RegexOption.IGNORE_CASE) }
