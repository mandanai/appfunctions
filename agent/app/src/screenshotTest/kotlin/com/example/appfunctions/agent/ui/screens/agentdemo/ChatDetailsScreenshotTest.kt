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

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.example.appfunctions.agent.data.LlmModel
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.db.entities.MessageEntity
import com.example.appfunctions.agent.data.db.entities.MessageProcessingStatus
import com.example.appfunctions.agent.data.db.entities.MessageRole
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.domain.AgentStatus
import com.example.appfunctions.agent.domain.chat.ChatNotice
import com.example.appfunctions.agent.domain.chat.ChatNoticeKind
import com.example.appfunctions.agent.domain.chat.ToolCallRecord
import com.example.appfunctions.agent.domain.chat.ToolCallState
import com.example.appfunctions.agent.domain.chat.toNotice
import com.example.appfunctions.agent.domain.execution.ConfirmationDecision
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.ui.theme.AppFunctionsAgentTheme

private val model = LlmModel(LlmProviderName.OPENAI_COMPATIBLE, "llama3.2")
private val profile = ProviderProfile("local", "Local Ollama", LlmProviderName.OPENAI_COMPATIBLE)
private val thread = ThreadEntity("thread-1", 0L, model, null, profile)

private fun message(
    id: String,
    at: Long,
    role: MessageRole,
    text: String,
    status: MessageProcessingStatus = MessageProcessingStatus.PROCESSED,
    notice: ChatNotice? = null,
    confirmationId: String? = null,
    confirmationDecision: String? = null,
    durationMillis: Long? = null,
    promptTokens: Int? = null,
    completionTokens: Int? = null,
    totalTokens: Int? = null,
) = MessageEntity(
    messageId = id,
    threadId = "thread-1",
    role = role,
    textContent = text,
    timestamp = at,
    processingStatus = status,
    confirmationId = confirmationId,
    noticeKind = notice?.kind?.name,
    noticeArgs = notice?.encodeArgs(),
    durationMillis = durationMillis,
    promptTokens = promptTokens,
    completionTokens = completionTokens,
    totalTokens = totalTokens,
    confirmationDecision = confirmationDecision,
)

private fun call(
    id: String,
    at: Long,
    state: ToolCallState,
    function: String = "AppFunctions#send",
    arguments: String = "{\"endpointValue\":\"Mali\",\"text\":\"On my way\"}",
    result: String? = "{\"messageId\":\"m-42\"}",
    duration: Long? = 340,
    reason: String? = null,
) = ToolCallRecord(id, "chat_send", function, "com.example.chatapp", arguments, state, result, reason, duration, 0, at)

@Composable
private fun Chat(
    uiState: AgentUiState.Loaded,
    darkTheme: Boolean = false,
) {
    AppFunctionsAgentTheme(darkTheme = darkTheme) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { AgentDemoContent(uiState = uiState, onEvent = {}) }
    }
}

private val toolConversation =
    AgentUiState.Loaded(
        currentThread = thread,
        messages =
            listOf(
                message("1", 1, MessageRole.USER, "Tell Mali I'm on my way and check my notes"),
                message(
                    "2",
                    50,
                    MessageRole.ASSISTANT,
                    "I told Mali you're on your way. The notes lookup failed, so I couldn't check them.",
                    durationMillis = 4_300,
                    promptTokens = 1_240,
                    completionTokens = 96,
                    totalTokens = 1_336,
                ),
            ),
        toolCalls =
            listOf(
                call("c1", 10, ToolCallState.SUCCEEDED),
                call(
                    "c2",
                    20,
                    ToolCallState.FAILED,
                    function = "NotesService#search",
                    arguments = "{\"query\":\"trip\"}",
                    result = "{\"status\":\"failed\",\"message\":\"The notes app isn't responding\"}",
                    duration = 12_400,
                    reason = "execution_error",
                ),
                call("c3", 30, ToolCallState.UNCERTAIN, duration = 30_000, result = "{\"status\":\"uncertain\"}", reason = "timeout"),
                call("c4", 40, ToolCallState.REJECTED, duration = null, result = "{\"status\":\"rejected\"}", reason = "invalid_arguments"),
            ),
    )

/** Screenshot test for the chat with tool calls in every kind of outcome and the cost of the turn under the answer. */
@PreviewTest
@Preview(showBackground = true, heightDp = 1100)
@Composable
fun ChatToolCallsScreenshotPreview() {
    Chat(toolConversation)
}

/** Screenshot test for the chat with tool calls in dark mode. */
@PreviewTest
@Preview(showBackground = true, heightDp = 1100, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun ChatToolCallsDarkScreenshotPreview() {
    Chat(toolConversation, darkTheme = true)
}

/** Screenshot test for a call that is still running, and one the app cut short without a result. */
@PreviewTest
@Preview(showBackground = true, heightDp = 700)
@Composable
fun ChatRunningToolCallScreenshotPreview() {
    Chat(
        AgentUiState.Loaded(
            currentThread = thread,
            status = AgentStatus.InvokingTool("AppFunctions#send", "com.example.chatapp"),
            messages = listOf(message("1", 1, MessageRole.USER, "Tell Mali I'm on my way")),
            toolCalls = listOf(call("c1", 10, ToolCallState.PENDING, result = null, duration = null)),
        ),
    )
}

/** Screenshot test for a Thai conversation, whose text the app must not assume is English. */
@PreviewTest
@Preview(showBackground = true, heightDp = 900)
@Composable
fun ChatThaiScreenshotPreview() {
    Chat(
        AgentUiState.Loaded(
            currentThread = thread,
            messages =
                listOf(
                    message("1", 1, MessageRole.USER, "ช่วยส่งข้อความบอกมาลีว่าฉันกำลังเดินทางไปหา แล้วเช็กโน้ตเรื่องทริปให้หน่อย"),
                    message(
                        "2",
                        50,
                        MessageRole.ASSISTANT,
                        "ส่งข้อความถึงมาลีแล้วค่ะ ส่วนโน้ตเรื่องทริปยังเปิดไม่ได้ ลองใหม่อีกครั้งภายหลังนะคะ" +
                            "\n\n- วันที่ **15 มีนาคม**\n- ที่พัก: *โรงแรมริมทะเล*",
                        durationMillis = 2_100,
                        totalTokens = 980,
                    ),
                ),
            toolCalls =
                listOf(
                    call("c1", 10, ToolCallState.SUCCEEDED, arguments = "{\"endpointValue\":\"มาลี\",\"text\":\"กำลังเดินทางไปหา\"}"),
                ),
        ),
    )
}

/** Screenshot test for the notices the agent writes itself, each shown from its data, and a saved confirmation answer. */
@PreviewTest
@Preview(showBackground = true, heightDp = 1500)
@Composable
fun ChatNoticesScreenshotPreview() {
    val failed = MessageProcessingStatus.FAILED
    Chat(
        AgentUiState.Loaded(
            currentThread = thread,
            messages =
                listOf(
                    message("1", 1, MessageRole.USER, "Hello"),
                    message("2", 2, MessageRole.ASSISTANT, "", failed, LlmError.Authentication("bad key").toNotice()),
                    message(
                        "3",
                        3,
                        MessageRole.ASSISTANT,
                        "",
                        failed,
                        LlmError.RateLimited("credit", null, quotaExhausted = true).toNotice(),
                    ),
                    message("4", 4, MessageRole.ASSISTANT, "", failed, ChatNotice(ChatNoticeKind.MODEL_ROUND_LIMIT, listOf("25"))),
                    message("5", 5, MessageRole.ASSISTANT, "", notice = ChatNotice(ChatNoticeKind.STOPPED_BY_USER), durationMillis = 8_700),
                    message(
                        "6",
                        6,
                        MessageRole.ASSISTANT,
                        "",
                        notice = ChatNotice(ChatNoticeKind.CONFIRMATION_POLICY, listOf("send", "com.example.chatapp")),
                        confirmationId = "conf-1",
                        confirmationDecision = ConfirmationDecision.DENIED.name,
                    ),
                ),
        ),
    )
}
