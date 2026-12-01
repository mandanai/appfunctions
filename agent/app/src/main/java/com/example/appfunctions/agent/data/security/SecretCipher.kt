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

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** Authenticated encryption of small blobs; the seam that lets unit tests avoid the Android Keystore. */
interface SecretCipher {
    /** Returns a self-contained blob that [decrypt] accepts only with the same [associatedData]. */
    fun encrypt(
        plaintext: ByteArray,
        associatedData: ByteArray,
    ): ByteArray

    /** Throws [GeneralSecurityException] when the blob is corrupt, was bound to other data, or its key is gone. */
    fun decrypt(
        blob: ByteArray,
        associatedData: ByteArray,
    ): ByteArray
}

/** The Keystore key that sealed a blob no longer exists. */
class SecretKeyMissingException(message: String) : GeneralSecurityException(message)

/** A stored blob is truncated or malformed, so no key could open it. */
class CorruptSecretException(message: String) : GeneralSecurityException(message)

/** AES-256-GCM under a non-exportable Android Keystore key; a blob is the 12-byte IV followed by the ciphertext. */
@Singleton
class KeystoreSecretCipher
    @Inject
    constructor() : SecretCipher {
        override fun encrypt(
            plaintext: ByteArray,
            associatedData: ByteArray,
        ): ByteArray {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            cipher.updateAAD(associatedData)
            return cipher.iv + cipher.doFinal(plaintext)
        }

        override fun decrypt(
            blob: ByteArray,
            associatedData: ByteArray,
        ): ByteArray {
            if (blob.size <= IV_BYTES) throw CorruptSecretException("Blob too short")
            val key = existingKey() ?: throw SecretKeyMissingException("Key is missing")
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, blob, 0, IV_BYTES))
            cipher.updateAAD(associatedData)
            return cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
        }

        private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

        private fun existingKey(): SecretKey? = keyStore().getKey(KEY_ALIAS, null) as? SecretKey

        @Synchronized
        private fun getOrCreateKey(): SecretKey {
            existingKey()?.let { return it }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(KEY_BITS)
                    .build(),
            )
            return generator.generateKey()
        }

        private companion object {
            const val ANDROID_KEYSTORE = "AndroidKeyStore"
            const val KEY_ALIAS = "provider_credentials_v1"
            const val TRANSFORMATION = "AES/GCM/NoPadding"
            const val KEY_BITS = 256
            const val IV_BYTES = 12
            const val TAG_BITS = 128
        }
    }
