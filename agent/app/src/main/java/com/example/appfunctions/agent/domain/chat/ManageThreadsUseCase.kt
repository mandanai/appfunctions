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

import android.os.Build
import com.example.appfunctions.agent.data.AppInteractionSessionRepository
import com.example.appfunctions.agent.data.ChatRepository
import com.example.appfunctions.agent.data.LlmModel
import com.example.appfunctions.agent.data.db.entities.ThreadEntity
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import dagger.Lazy
import kotlinx.coroutines.flow.Flow
import java.util.UUID
import javax.inject.Inject

/** Use case to manage chat threads. */
class ManageThreadsUseCase
    @Inject
    constructor(
        private val chatRepository: ChatRepository,
        private val appInteractionSessionRepository: Lazy<AppInteractionSessionRepository>,
    ) {
        /** Returns a flow of all threads. */
        fun getThreads(): Flow<List<ThreadEntity>> {
            return chatRepository.getThreads()
        }

        /** Returns a flow of a specific thread. */
        fun getThread(threadId: String): Flow<ThreadEntity?> {
            return chatRepository.getThread(threadId)
        }

        /** Creates a thread bound to a snapshot of [profile] running [llmModel]. */
        suspend fun createThread(
            profile: ProviderProfile,
            llmModel: LlmModel,
        ): String {
            requireMatching(profile, llmModel)
            val threadId = UUID.randomUUID().toString()
            val thread =
                ThreadEntity(
                    threadId = threadId,
                    createdAt = System.currentTimeMillis(),
                    llmModel = llmModel,
                    latestInteractionId = null,
                    providerSnapshot = profile,
                )
            chatRepository.createThread(thread)
            return threadId
        }

        /**
         * Binds an existing thread to a new snapshot of [profile] and [llmModel]. It takes effect from
         * the thread's next message; a tool loop already running keeps what it started with.
         */
        suspend fun rebindThread(
            threadId: String,
            profile: ProviderProfile,
            llmModel: LlmModel,
        ) {
            requireMatching(profile, llmModel)
            chatRepository.updateThreadBinding(threadId, llmModel, profile)
        }

        private fun requireMatching(
            profile: ProviderProfile,
            llmModel: LlmModel,
        ) = require(profile.providerType == llmModel.providerName) {
            "Profile '${profile.displayName}' is a ${profile.providerType} profile, not ${llmModel.providerName}"
        }

        /** Deletes a thread and closes any [android.app.AppInteractionSession] cached for it. */
        suspend fun deleteThread(threadId: String) {
            chatRepository.deleteThread(threadId)
            if (Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.CINNAMON_BUN_2) {
                appInteractionSessionRepository.get().invalidateSession(threadId)
            }
        }
    }
