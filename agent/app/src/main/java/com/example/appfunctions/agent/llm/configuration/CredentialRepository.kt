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
package com.example.appfunctions.agent.llm.configuration

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Encrypted storage for provider credentials, kept apart from profile settings so a secret never
 * rides along in an object that gets logged or serialized.
 */
interface CredentialRepository {
    /** The secret for [ref], or null if none is stored or it can no longer be decrypted. */
    suspend fun get(ref: CredentialRef): Secret?

    suspend fun put(
        ref: CredentialRef,
        secret: Secret,
    )

    suspend fun delete(ref: CredentialRef)

    suspend fun clearAll()

    /**
     * An opaque value for each stored ref that changes whenever that ref's secret is written, so
     * anything derived from a credential can refresh when the user replaces a key, not only when one
     * is added or removed.
     */
    fun versions(): Flow<Map<CredentialRef, Int>>

    /** The refs that currently have a stored entry; emits again whenever one is added or removed. */
    fun storedRefs(): Flow<Set<CredentialRef>> = versions().map { it.keys }.distinctUntilChanged()
}

fun CredentialRepository.has(ref: CredentialRef): Flow<Boolean> = storedRefs().map { ref in it }
