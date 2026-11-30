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

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.Secret
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.GeneralSecurityException

/** Exercises the real Android Keystore, which unit tests can't; credential migration depends on it round-tripping. */
@RunWith(AndroidJUnit4::class)
class KeystoreSecretCipherTest {
    private val cipher = KeystoreSecretCipher()
    private val plaintext = "sk-integration-test".toByteArray()
    private val aad = "ref-1".toByteArray()

    @Test
    fun roundTrip_returnsThePlaintext() {
        val blob = cipher.encrypt(plaintext, aad)

        assertFalse(String(blob, Charsets.ISO_8859_1).contains("sk-integration-test"))
        assertArrayEquals(plaintext, cipher.decrypt(blob, aad))
    }

    @Test
    fun everyEncryptionUsesAFreshIv() {
        assertNotEquals(cipher.encrypt(plaintext, aad).toList(), cipher.encrypt(plaintext, aad).toList())
    }

    @Test(expected = GeneralSecurityException::class)
    fun decrypt_withOtherAssociatedData_fails() {
        cipher.decrypt(cipher.encrypt(plaintext, aad), "ref-2".toByteArray())
    }

    @Test(expected = GeneralSecurityException::class)
    fun decrypt_ofATamperedBlob_fails() {
        val blob = cipher.encrypt(plaintext, aad)
        blob[blob.lastIndex] = (blob.last().toInt() xor 1).toByte()

        cipher.decrypt(blob, aad)
    }

    @Test(expected = GeneralSecurityException::class)
    fun decrypt_ofATruncatedBlob_fails() {
        cipher.decrypt(ByteArray(4), aad)
    }

    @Test
    fun repository_overTheRealCipher_storesReplacesAndDeletes() =
        runBlocking {
            val file =
                File(
                    ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir,
                    "cred-${System.nanoTime()}.preferences_pb",
                )
            try {
                val repository = KeystoreCredentialRepository(PreferenceDataStoreFactory.create(produceFile = { file }), cipher)
                val ref = CredentialRef("integration")

                repository.put(ref, Secret("key-A"))
                val first = repository.versions().first()[ref]
                assertEquals("key-A", repository.get(ref)?.reveal())

                repository.put(ref, Secret("key-A"))
                assertNotEquals("re-writing the same value still changes the stored blob", first, repository.versions().first()[ref])

                repository.put(ref, Secret("key-B"))
                assertEquals("key-B", repository.get(ref)?.reveal())

                repository.delete(ref)
                assertNull(repository.get(ref))
            } finally {
                file.delete()
            }
        }
}
