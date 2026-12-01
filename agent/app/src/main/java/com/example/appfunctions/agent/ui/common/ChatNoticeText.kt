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
package com.example.appfunctions.agent.ui.common

import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.domain.chat.ChatNotice
import com.example.appfunctions.agent.domain.chat.ChatNoticeKind
import com.example.appfunctions.agent.domain.chat.toLlmError

/** What a notice the agent wrote says, in the language of the device. */
fun ChatNotice.toUiText(): UiText {
    val first = args.getOrNull(0).orEmpty()
    val second = args.getOrNull(1).orEmpty()
    return when (kind) {
        ChatNoticeKind.STOPPED_BY_USER -> UiText(R.string.chat_notice_stopped)
        ChatNoticeKind.MODEL_ROUND_LIMIT -> UiText(R.string.chat_notice_round_limit, listOf(first))
        ChatNoticeKind.TURN_TIME_LIMIT -> UiText(R.string.chat_notice_time_limit, listOf(first))
        ChatNoticeKind.ALL_CALLS_REFUSED -> UiText(R.string.chat_notice_calls_refused, listOf(first))
        ChatNoticeKind.OUTPUT_TRUNCATED -> UiText(R.string.chat_notice_output_truncated)
        ChatNoticeKind.PROVIDER_NOT_CONFIGURED -> UiText(R.string.chat_notice_provider_not_configured, listOf(first))
        ChatNoticeKind.PROVIDER_UNAVAILABLE -> UiText(R.string.chat_notice_provider_unavailable, listOf(first))
        ChatNoticeKind.LLM_ERROR -> toLlmError()?.toUiText() ?: UiText(R.string.chat_notice_unknown_error)
        ChatNoticeKind.UNEXPECTED_ERROR -> UiText(R.string.chat_notice_unexpected, listOf(first))
        ChatNoticeKind.CONFIRMATION_POLICY -> UiText(R.string.chat_notice_confirm_policy, listOf(first, second))
        ChatNoticeKind.CONFIRMATION_REPEAT -> UiText(R.string.chat_notice_confirm_repeat, listOf(first, second))
        ChatNoticeKind.LIVE_NOT_AVAILABLE -> UiText(R.string.chat_notice_live_unavailable, listOf(first))
        ChatNoticeKind.LIVE_SESSION_ERROR -> UiText(R.string.chat_notice_live_error, listOf(first))
        ChatNoticeKind.ACTION_LAUNCHED -> UiText(R.string.chat_notice_action_launched, listOf(first, second))
        ChatNoticeKind.ACTION_LAUNCH_FAILED ->
            UiText(
                R.string.chat_notice_action_failed,
                listOf(first, second, args.getOrNull(2).orEmpty()),
            )
    }
}
