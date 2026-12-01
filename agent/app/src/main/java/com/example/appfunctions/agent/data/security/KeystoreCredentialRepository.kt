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

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.appfunctions.agent.llm.configuration.CredentialRead
import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.CredentialRepository
import com.example.appfunctions.agent.llm.configuration.Secret
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.UnrecoverableKeyException
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton

/** Marks the DataStore that holds only encrypted credentials, which backup rules exclude. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class CredentialsDataStore

/**
 * Keeps each secret as a [SecretCipher] blob bound to its own ref. An entry is purged only when it
 * can never be decrypted again (a bad tag, an invalidated or missing key, a corrupt blob); a
 * non-secret marker then records that, so the person can be told to re-enter it. Any other failure
 * is treated as passing and leaves the entry alone.
 */
@Singleton
class KeystoreCredentialRepository
    @Inject
    constructor(
        @CredentialsDataStore private val dataStore: DataStore<Preferences>,
        private val cipher: SecretCipher,
    ) : CredentialRepository {
        override suspend fun get(ref: CredentialRef): Secret? = (read(ref) as? CredentialRead.Present)?.secret

        override suspend fun read(ref: CredentialRef): CredentialRead {
            val preferences = dataStore.data.first()
            val encoded =
                preferences[keyFor(ref)]
                    ?: return if (preferences[invalidatedKeyFor(ref)] == true) CredentialRead.Invalidated else CredentialRead.Absent
            return when (val outcome = decrypt(ref, encoded)) {
                is Decryption.Success -> CredentialRead.Present(Secret(String(outcome.plaintext, Charsets.UTF_8)))
                Decryption.Permanent -> {
                    markInvalidated(ref)
                    CredentialRead.Invalidated
                }
                Decryption.Transient -> CredentialRead.Unavailable
            }
        }

        override suspend fun isInvalidated(ref: CredentialRef): Boolean = dataStore.data.first()[invalidatedKeyFor(ref)] == true

        override suspend fun put(
            ref: CredentialRef,
            secret: Secret,
        ) {
            val blob = cipher.encrypt(secret.reveal().toByteArray(Charsets.UTF_8), ref.aad())
            dataStore.edit {
                it[keyFor(ref)] = Base64.getEncoder().encodeToString(blob)
                it.remove(invalidatedKeyFor(ref))
            }
        }

        override suspend fun delete(ref: CredentialRef) {
            dataStore.edit {
                it.remove(keyFor(ref))
                it.remove(invalidatedKeyFor(ref))
            }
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

        private suspend fun markInvalidated(ref: CredentialRef) {
            dataStore.edit {
                it.remove(keyFor(ref))
                it[invalidatedKeyFor(ref)] = true
            }
        }

        private sealed interface Decryption {
            class Success(val plaintext: ByteArray) : Decryption

            data object Permanent : Decryption

            data object Transient : Decryption
        }

        // Decrypt runs off any suspension point, so catching broadly can't swallow a CancellationException.
        private fun decrypt(
            ref: CredentialRef,
            encoded: String,
        ): Decryption =
            try {
                Decryption.Success(cipher.decrypt(Base64.getDecoder().decode(encoded), ref.aad()))
            } catch (e: Exception) {
                val permanent = e.isPermanentFailure()
                val action = if (permanent) "dropping it" else "keeping it"
                Log.w(TAG, "Credential '${ref.id}' could not be decrypted (${e.javaClass.simpleName}); $action")
                if (permanent) Decryption.Permanent else Decryption.Transient
            }

        private fun Exception.isPermanentFailure(): Boolean =
            this is AEADBadTagException ||
                this is KeyPermanentlyInvalidatedException ||
                this is UnrecoverableKeyException ||
                this is SecretKeyMissingException ||
                this is CorruptSecretException ||
                this is IllegalArgumentException

        private fun keyFor(ref: CredentialRef) = stringPreferencesKey(KEY_PREFIX + ref.id)

        private fun invalidatedKeyFor(ref: CredentialRef) = booleanPreferencesKey(INVALIDATED_PREFIX + ref.id)

        private fun CredentialRef.aad(): ByteArray = id.toByteArray(Charsets.UTF_8)

        private companion object {
            const val TAG = "CredentialRepository"
            const val KEY_PREFIX = "cred_"
            const val INVALIDATED_PREFIX = "inv_"
        }
    }
