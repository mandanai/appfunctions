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
    /** The secret for [ref], or null if none is stored or it can't be decrypted now; see [read] for which. */
    suspend fun get(ref: CredentialRef): Secret?

    /**
     * Like [get], but says why there is no secret: a repository that can fail to decrypt reports
     * [CredentialRead.Invalidated] for an entry lost for good and [CredentialRead.Unavailable] for a
     * failure that may pass, which it never purges.
     */
    suspend fun read(ref: CredentialRef): CredentialRead = get(ref)?.let { CredentialRead.Present(it) } ?: CredentialRead.Absent

    /** Whether the entry for [ref] was lost because it could no longer be decrypted, without trying to decrypt anything. */
    suspend fun isInvalidated(ref: CredentialRef): Boolean = false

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

/** What reading a stored credential came to. */
sealed interface CredentialRead {
    data class Present(val secret: Secret) : CredentialRead

    data object Absent : CredentialRead

    /** The entry can never be decrypted again, for instance because the Keystore key was invalidated; it was removed. */
    data object Invalidated : CredentialRead

    /** Decrypting failed for a reason that may pass, such as a busy Keystore; the entry is kept. */
    data object Unavailable : CredentialRead
}

fun CredentialRepository.has(ref: CredentialRef): Flow<Boolean> = storedRefs().map { ref in it }
