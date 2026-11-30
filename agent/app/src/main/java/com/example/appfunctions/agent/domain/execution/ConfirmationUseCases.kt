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
package com.example.appfunctions.agent.domain.execution

import com.example.appfunctions.agent.data.ConfirmationRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

/** What the chat knows about confirmations: which wait for an answer and how the others ended. */
data class ConfirmationState(
    val pending: Map<String, ConfirmationRequest> = emptyMap(),
    val decisions: Map<String, ConfirmationDecision> = emptyMap(),
)

class ObserveConfirmationsUseCase
    @Inject
    constructor(private val confirmations: ConfirmationRepository) {
        operator fun invoke(): Flow<ConfirmationState> =
            combine(confirmations.pending, confirmations.decisions) { pending, decisions -> ConfirmationState(pending, decisions) }
    }

class ResolveConfirmationUseCase
    @Inject
    constructor(private val confirmations: ConfirmationRepository) {
        operator fun invoke(
            confirmationId: String,
            decision: ConfirmationDecision,
        ): Boolean = confirmations.resolve(confirmationId, decision)
    }
