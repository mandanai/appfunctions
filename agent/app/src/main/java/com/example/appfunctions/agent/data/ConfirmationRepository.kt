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
package com.example.appfunctions.agent.data

import com.example.appfunctions.agent.domain.execution.ConfirmationDecision
import com.example.appfunctions.agent.domain.execution.ConfirmationRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** The confirmations of this process: which wait for an answer and how the others ended. It is never persisted. */
@Singleton
class ConfirmationRepository
    @Inject
    constructor() {
        private val waiting = ConcurrentHashMap<String, CompletableDeferred<ConfirmationDecision>>()
        private val _pending = MutableStateFlow<Map<String, ConfirmationRequest>>(emptyMap())
        private val _decisions = MutableStateFlow<Map<String, ConfirmationDecision>>(emptyMap())

        /** The confirmations waiting for an answer, with what each asks the person to approve. Held in memory only. */
        val pending: StateFlow<Map<String, ConfirmationRequest>> = _pending.asStateFlow()

        /** How each finished confirmation of this process ended; one from an earlier process has no entry. */
        val decisions: StateFlow<Map<String, ConfirmationDecision>> = _decisions.asStateFlow()

        /** Opens [confirmationId] for [request] and suspends until it is [resolve]d; the entry is closed as expired if this is cancelled. */
        suspend fun await(
            confirmationId: String,
            request: ConfirmationRequest,
        ): ConfirmationDecision {
            val answer = CompletableDeferred<ConfirmationDecision>()
            waiting[confirmationId] = answer
            _pending.update { it + (confirmationId to request) }
            return try {
                answer.await().also { close(confirmationId, it) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                close(confirmationId, ConfirmationDecision.EXPIRED)
                throw e
            }
        }

        /** Answers a waiting confirmation; false when nothing is waiting under [confirmationId]. */
        fun resolve(
            confirmationId: String,
            decision: ConfirmationDecision,
        ): Boolean = waiting[confirmationId]?.complete(decision) ?: false

        /** Ends [confirmationId] with [decision] without anyone answering, such as when it times out. */
        fun expire(confirmationId: String) {
            waiting[confirmationId]?.complete(ConfirmationDecision.EXPIRED)
        }

        private fun close(
            confirmationId: String,
            decision: ConfirmationDecision,
        ) {
            waiting.remove(confirmationId)
            _pending.update { it - confirmationId }
            _decisions.update { it + (confirmationId to decision) }
        }
    }
