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
package com.example.appfunctions.agent.data.security

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.CredentialRepository
import com.example.appfunctions.agent.llm.configuration.Secret
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.Base64
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton

/** Marks the DataStore that holds only encrypted credentials, which backup rules exclude. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class CredentialsDataStore

/**
 * Keeps each secret as a [SecretCipher] blob bound to its own ref. An entry that can't be
 * decrypted, for instance after the Keystore key was invalidated, counts as missing and is purged.
 */
@Singleton
class KeystoreCredentialRepository
    @Inject
    constructor(
        @CredentialsDataStore private val dataStore: DataStore<Preferences>,
        private val cipher: SecretCipher,
    ) : CredentialRepository {
        override suspend fun get(ref: CredentialRef): Secret? {
            val encoded = dataStore.data.first()[keyFor(ref)] ?: return null
            val plaintext = decryptOrNull(ref, encoded)
            if (plaintext == null) delete(ref)
            return plaintext?.let { Secret(String(it, Charsets.UTF_8)) }
        }

        override suspend fun put(
            ref: CredentialRef,
            secret: Secret,
        ) {
            val blob = cipher.encrypt(secret.reveal().toByteArray(Charsets.UTF_8), ref.aad())
            dataStore.edit { it[keyFor(ref)] = Base64.getEncoder().encodeToString(blob) }
        }

        override suspend fun delete(ref: CredentialRef) {
            dataStore.edit { it.remove(keyFor(ref)) }
        }

        override suspend fun clearAll() {
            dataStore.edit { it.clear() }
        }

        // Every write uses a fresh IV, so the stored blob, and with it this hash, changes on each put.
        override fun versions(): Flow<Map<CredentialRef, Int>> =
            dataStore.data
                .map { preferences ->
                    preferences.asMap()
                        .filterKeys { it.name.startsWith(KEY_PREFIX) }
                        .entries
                        .associate { (key, blob) -> CredentialRef(key.name.removePrefix(KEY_PREFIX)) to blob.hashCode() }
                }
                .distinctUntilChanged()

        // Decrypt runs off any suspension point, so catching broadly can't swallow a CancellationException.
        private fun decryptOrNull(
            ref: CredentialRef,
            encoded: String,
        ): ByteArray? =
            try {
                cipher.decrypt(Base64.getDecoder().decode(encoded), ref.aad())
            } catch (e: Exception) {
                Log.w(TAG, "Dropping credential '${ref.id}' that can no longer be decrypted: ${e.javaClass.simpleName}")
                null
            }

        private fun keyFor(ref: CredentialRef) = stringPreferencesKey(KEY_PREFIX + ref.id)

        private fun CredentialRef.aad(): ByteArray = id.toByteArray(Charsets.UTF_8)

        private companion object {
            const val TAG = "CredentialRepository"
            const val KEY_PREFIX = "cred_"
        }
    }
