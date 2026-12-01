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

import java.security.GeneralSecurityException
import java.security.KeyStoreException
import javax.crypto.AEADBadTagException

/** A reversible, non-secure stand-in that, like GCM, rejects a blob presented with other associated data. */
class FakeSecretCipher : SecretCipher {
    /** When true, every decrypt fails as if the Keystore key had been invalidated. */
    var keyInvalidated = false

    /** When true, every encrypt fails as if the Keystore were unusable. */
    var encryptFails = false

    /** When true, every decrypt fails the way a busy or locked Keystore does, which passes on its own. */
    var transientFailure = false

    override fun encrypt(
        plaintext: ByteArray,
        associatedData: ByteArray,
    ): ByteArray {
        if (encryptFails) throw GeneralSecurityException("Keystore unavailable")
        return tag(associatedData) + plaintext.reversedArray()
    }

    override fun decrypt(
        blob: ByteArray,
        associatedData: ByteArray,
    ): ByteArray {
        if (transientFailure) throw KeyStoreException("Keystore busy")
        if (keyInvalidated) throw SecretKeyMissingException("Key permanently invalidated")
        val tag = tag(associatedData)
        if (blob.size < tag.size || !blob.copyOfRange(0, tag.size).contentEquals(tag)) throw AEADBadTagException("Bad tag")
        return blob.copyOfRange(tag.size, blob.size).reversedArray()
    }

    private fun tag(associatedData: ByteArray): ByteArray =
        byteArrayOf(associatedData.contentHashCode().toByte(), associatedData.size.toByte())
}
