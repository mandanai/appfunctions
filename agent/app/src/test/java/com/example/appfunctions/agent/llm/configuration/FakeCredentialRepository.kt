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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** In-memory credentials; like the real repository, every put counts as a change even if the value is the same. */
class FakeCredentialRepository : CredentialRepository {
    private class Entry(val secret: Secret, val version: Int)

    private val entries = MutableStateFlow<Map<CredentialRef, Entry>>(emptyMap())
    private var nextVersion = 0

    /** How many times a secret was written. */
    var putCount = 0
        private set

    override suspend fun get(ref: CredentialRef): Secret? = entries.value[ref]?.secret

    override suspend fun put(
        ref: CredentialRef,
        secret: Secret,
    ) {
        putCount++
        entries.value += ref to Entry(secret, nextVersion++)
    }

    override suspend fun delete(ref: CredentialRef) {
        entries.value -= ref
    }

    override suspend fun clearAll() {
        entries.value = emptyMap()
    }

    override fun versions(): Flow<Map<CredentialRef, Int>> = entries.map { all -> all.mapValues { it.value.version } }
}
