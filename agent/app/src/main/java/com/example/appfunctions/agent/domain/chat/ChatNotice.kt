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

import com.example.appfunctions.agent.data.db.entities.MessageEntity
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.NetworkFailureKind
import com.example.appfunctions.agent.llm.security.Redactor
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** What the agent itself tells the person in the chat, as opposed to what the model says. */
enum class ChatNoticeKind {
    STOPPED_BY_USER,

    /** [ChatNotice.args]: the most model calls a turn may make. */
    MODEL_ROUND_LIMIT,

    /** [ChatNotice.args]: the most seconds a turn may take. */
    TURN_TIME_LIMIT,

    /** [ChatNotice.args]: how many rounds in a row had every call refused. */
    ALL_CALLS_REFUSED,

    /** The reply was cut off by the output limit while it was calling functions, so none of them ran. */
    OUTPUT_TRUNCATED,

    /** [ChatNotice.args]: the name of the provider that isn't set up. */
    PROVIDER_NOT_CONFIGURED,
    PROVIDER_UNAVAILABLE,

    /** [ChatNotice.args]: see [LlmError.toNotice]. */
    LLM_ERROR,

    /** [ChatNotice.args]: what went wrong, in the words of the exception. */
    UNEXPECTED_ERROR,

    /** [ChatNotice.args]: the function name and its app, for a call the person must approve. */
    CONFIRMATION_POLICY,

    /** [ChatNotice.args]: the function name and its app, for a call that may already have run once. */
    CONFIRMATION_REPEAT,

    /** [ChatNotice.args]: the name of the provider that has no live voice. */
    LIVE_NOT_AVAILABLE,

    /** [ChatNotice.args]: what went wrong with the live voice session, in the words of the error. */
    LIVE_SESSION_ERROR,

    /** [ChatNotice.args]: the function name and its app, for an action the app handed to the person and that was opened. */
    ACTION_LAUNCHED,

    /** [ChatNotice.args]: the function name, its app and why the action could not be opened. */
    ACTION_LAUNCH_FAILED,
}

/**
 * A message written by the agent, kept as data so the chat can show it in the language of the device. Saved
 * messages also keep an English text, for anything that reads them without knowing about notices.
 */
data class ChatNotice(
    val kind: ChatNoticeKind,
    val args: List<String> = emptyList(),
) {
    fun encodeArgs(): String = Json.encodeToString(args)

    companion object {
        /** The notice saved as [kind] and [args], or null if it isn't one, or was written by a version that knew other kinds. */
        fun from(
            kind: String?,
            args: String?,
        ): ChatNotice? {
            val noticeKind = ChatNoticeKind.entries.firstOrNull { it.name == kind } ?: return null
            val decoded =
                try {
                    args?.let { Json.decodeFromString<List<String>>(it) }.orEmpty()
                } catch (e: SerializationException) {
                    emptyList()
                }
            return ChatNotice(noticeKind, decoded)
        }
    }
}

fun MessageEntity.notice(): ChatNotice? = ChatNotice.from(noticeKind, noticeArgs)

/** Keeps the kind of error and what's needed to explain it, so the chat can word it in the person's language. */
fun LlmError.toNotice(): ChatNotice {
    val message = Redactor.Default.redactText(message)
    return ChatNotice(
        ChatNoticeKind.LLM_ERROR,
        when (this) {
            is LlmError.Authentication -> listOf("auth", message)
            is LlmError.RateLimited -> listOf(if (quotaExhausted) "quota" else "rate", message, retryAfterSeconds?.toString().orEmpty())
            is LlmError.InvalidRequest -> listOf("invalid", message)
            is LlmError.Server -> listOf("server", message, status.toString())
            is LlmError.Network -> listOf("network", message, kind.name)
            is LlmError.NotConfigured -> listOf("not_configured", message)
            is LlmError.Unsupported -> listOf("unsupported", capability)
            is LlmError.MalformedResponse -> listOf("malformed", message)
        },
    )
}

/** The error a [ChatNoticeKind.LLM_ERROR] notice describes; null for any other notice or an unreadable one. */
fun ChatNotice.toLlmError(): LlmError? {
    if (kind != ChatNoticeKind.LLM_ERROR) return null
    val type = args.getOrNull(0) ?: return null
    val message = args.getOrNull(1).orEmpty()
    val extra = args.getOrNull(2).orEmpty()
    return when (type) {
        "auth" -> LlmError.Authentication(message)
        "rate" -> LlmError.RateLimited(message, extra.toLongOrNull())
        "quota" -> LlmError.RateLimited(message, extra.toLongOrNull(), quotaExhausted = true)
        "invalid" -> LlmError.InvalidRequest(message)
        "server" -> LlmError.Server(extra.toIntOrNull() ?: 0, message)
        "network" ->
            LlmError.Network(
                message,
                kind = NetworkFailureKind.entries.firstOrNull { it.name == extra } ?: NetworkFailureKind.OTHER,
            )
        "not_configured" -> LlmError.NotConfigured(message)
        "unsupported" -> LlmError.Unsupported(message)
        "malformed" -> LlmError.MalformedResponse(message)
        else -> null
    }
}
