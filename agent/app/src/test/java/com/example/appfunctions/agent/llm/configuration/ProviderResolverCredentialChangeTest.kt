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

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.appfunctions.agent.data.security.FakeSecretCipher
import com.example.appfunctions.agent.data.security.KeystoreCredentialRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Runs against the real [KeystoreCredentialRepository], whose change signal the in-memory fake can't vouch for. */
class ProviderResolverCredentialChangeTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun readyConfigurations_refreshWhenAKeyIsReplacedUnderTheSameRef() =
        runBlocking {
            val credentials =
                KeystoreCredentialRepository(
                    PreferenceDataStoreFactory.create(produceFile = { temporaryFolder.newFile("credentials.preferences_pb") }),
                    FakeSecretCipher(),
                )
            val resolver = DefaultProviderResolver(FakeProviderProfileRepository(), credentials, BuiltInGeminiKey(null))
            val ref = CredentialRef(ProviderProfile.DEFAULT_GEMINI_ID)
            credentials.put(ref, Secret("key-A"))
            val seen = Channel<String?>(Channel.UNLIMITED)
            val collector = launch { resolver.readyConfigurations().collect { seen.send(it.singleOrNull()?.apiKey?.reveal()) } }

            withTimeout(TIMEOUT_MILLIS) {
                assertEquals("key-A", seen.receive())

                credentials.put(ref, Secret("key-B"))
                assertEquals("key-B", seen.receive())
            }
            collector.cancel()
        }

    private companion object {
        const val TIMEOUT_MILLIS = 5_000L
    }
}
