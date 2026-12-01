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
package com.example.appfunctions.agent.domain.chat

import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.NetworkFailureKind
import com.example.appfunctions.agent.llm.core.TokenUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ChatNoticeTest {
    @Test
    fun aNoticeSurvivesBeingSavedAndRead() {
        val notice = ChatNotice(ChatNoticeKind.CONFIRMATION_POLICY, listOf("send", "com.example.chat"))

        assertEquals(notice, ChatNotice.from(ChatNoticeKind.CONFIRMATION_POLICY.name, notice.encodeArgs()))
    }

    @Test
    fun aNoticeWithThaiOrQuotedTextKeepsItsArguments() {
        val notice = ChatNotice(ChatNoticeKind.UNEXPECTED_ERROR, listOf("เกิดข้อผิดพลาด \"x\""))

        assertEquals(notice, ChatNotice.from(notice.kind.name, notice.encodeArgs()))
    }

    @Test
    fun aKindFromAnotherVersion_orNoKind_isNoNotice() {
        assertNull(ChatNotice.from("SOMETHING_NEW", "[]"))
        assertNull(ChatNotice.from(null, null))
    }

    @Test
    fun unreadableArgumentsMeanNoArguments_notALostMessage() {
        assertEquals(ChatNotice(ChatNoticeKind.STOPPED_BY_USER), ChatNotice.from(ChatNoticeKind.STOPPED_BY_USER.name, "not json"))
        assertEquals(ChatNotice(ChatNoticeKind.STOPPED_BY_USER), ChatNotice.from(ChatNoticeKind.STOPPED_BY_USER.name, null))
    }

    @Test
    fun everyKindOfLlmError_roundTripsThroughANotice() {
        val errors =
            listOf(
                LlmError.Authentication("bad key"),
                LlmError.RateLimited("slow", 7),
                LlmError.RateLimited("no credit", null, quotaExhausted = true),
                LlmError.InvalidRequest("unknown model"),
                LlmError.Server(503, "busy"),
                LlmError.Network("no route", kind = NetworkFailureKind.TLS),
                LlmError.NotConfigured("add a key"),
                LlmError.Unsupported("streaming"),
                LlmError.MalformedResponse("not json"),
            )

        errors.forEach { error ->
            val notice = error.toNotice()
            val saved = ChatNotice.from(notice.kind.name, notice.encodeArgs())!!

            assertEquals(ChatNoticeKind.LLM_ERROR, saved.kind)
            assertEquals(error.javaClass, saved.toLlmError()?.javaClass)
            if (error is LlmError.Network) assertEquals(error.kind, (saved.toLlmError() as LlmError.Network).kind)
            if (error is LlmError.Server) assertEquals(error.status, (saved.toLlmError() as LlmError.Server).status)
            if (error is LlmError.RateLimited) {
                assertEquals(error.quotaExhausted, (saved.toLlmError() as LlmError.RateLimited).quotaExhausted)
                assertEquals(error.retryAfterSeconds, (saved.toLlmError() as LlmError.RateLimited).retryAfterSeconds)
            }
        }
    }

    @Test
    fun onlyAnErrorNoticeDescribesAnError() {
        assertNull(ChatNotice(ChatNoticeKind.STOPPED_BY_USER).toLlmError())
        assertNull(ChatNotice(ChatNoticeKind.LLM_ERROR, listOf("something-else")).toLlmError())
        assertNull(ChatNotice(ChatNoticeKind.LLM_ERROR).toLlmError())
    }

    @Test
    fun usageIsSummedAcrossCalls_andACountNobodyReportedStaysUnknown() {
        val usage = TurnUsage()
        usage.add(TokenUsage(10, 2, 12))
        usage.add(null)
        usage.add(TokenUsage(5, null, null))

        assertEquals(TurnStats(900, 15, 2, 12), usage.toStats(900))
    }

    @Test
    fun noUsageAtAll_meansNoTokenCounts() {
        val stats = TurnUsage().toStats(100)

        assertEquals(TurnStats(100, null, null, null), stats)
        assertEquals(false, stats.hasTokens)
    }

    @Test
    fun anLlmErrorNotice_neverCarriesACredentialFromTheServerMessage() {
        val notice = LlmError.InvalidRequest("rejected Authorization: Bearer abcdefghij at ?key=AIzaSy123456789").toNotice()

        val stored = notice.encodeArgs()

        assertFalse(stored.contains("abcdefghij"))
        assertFalse(stored.contains("AIzaSy"))
    }
}
