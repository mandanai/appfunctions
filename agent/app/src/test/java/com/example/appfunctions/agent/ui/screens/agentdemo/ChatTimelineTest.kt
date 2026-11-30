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
import com.example.appfunctions.agent.data.db.entities.MessageProcessingStatus
import com.example.appfunctions.agent.data.db.entities.MessageRole
import com.example.appfunctions.agent.domain.chat.ToolCallRecord
import com.example.appfunctions.agent.domain.chat.ToolCallState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTimelineTest {
    private fun message(
        id: String,
        at: Long,
    ) = MessageEntity(id, "t", MessageRole.ASSISTANT, id, at, MessageProcessingStatus.PROCESSED)

    private fun call(
        id: String,
        at: Long,
    ) = ToolCallRecord(id, "w", "f", "p", "{}", ToolCallState.SUCCEEDED, "ok", null, null, 0, at)

    @Test
    fun messagesAndCallsAreMergedByTime() {
        val timeline = buildTimeline(listOf(message("a", 1), message("b", 30)), listOf(call("c1", 10), call("c2", 20)))

        assertEquals(listOf("m:a", "t:c1", "t:c2", "m:b"), timeline.map { it.key })
    }

    @Test
    fun atTheSameMomentWhatWasSaidComesBeforeTheCall() {
        val timeline = buildTimeline(listOf(message("a", 5)), listOf(call("c1", 5)))

        assertEquals(listOf("m:a", "t:c1"), timeline.map { it.key })
    }

    @Test
    fun withoutCallsTheTimelineIsTheMessages() {
        assertEquals(listOf("m:a", "m:b"), buildTimeline(listOf(message("a", 1), message("b", 2)), emptyList()).map { it.key })
    }

    @Test
    fun aMentionIsFoundOnlyForTheAppsNamed() {
        val regex = mentionRegex(listOf("Chat", "Notes"))!!

        assertEquals(listOf("@Chat", "@notes"), regex.findAll("hello @Chat and @notes").map { it.value }.toList())
        assertFalse(regex.containsMatchIn("hello @Mail"))
    }

    @Test
    fun aMentionEndsAtTheNextLetterOrDigit_soChatBotIsNotChat() {
        val regex = mentionRegex(listOf("Chat"))!!

        assertFalse(regex.containsMatchIn("@ChatBot"))
        assertFalse(regex.containsMatchIn("@Chat2"))
        assertTrue(regex.containsMatchIn("@Chat, hi"))
        assertTrue(regex.containsMatchIn("@Chat"))
    }

    @Test
    fun thaiAppNamesAreFoundWhenFollowedByASpaceOrPunctuation() {
        val regex = mentionRegex(listOf("แชท"))!!

        assertTrue(regex.containsMatchIn("ส่งข้อความ @แชท "))
        assertTrue(regex.containsMatchIn("@แชท."))
        assertTrue(regex.containsMatchIn("@แชท"))
        assertFalse(regex.containsMatchIn("@แชทใหม่"))
    }

    @Test
    fun aLabelWithRegexCharactersIsTakenLiterally() {
        val regex = mentionRegex(listOf("C++ (beta)"))!!

        assertTrue(regex.containsMatchIn("@C++ (beta) go"))
        assertFalse(regex.containsMatchIn("@C (beta)"))
    }

    @Test
    fun noAppsMeansNoRegex() {
        assertNull(mentionRegex(emptyList()))
        assertNotNull(mentionRegex(listOf("a")))
    }
}
