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
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.appfunctions.agent.llm.configuration.CredentialRead
import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.configuration.has
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KeystoreCredentialRepositoryTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var cipher: FakeSecretCipher
    private lateinit var repository: KeystoreCredentialRepository

    private val ref = CredentialRef("p1")

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any<String>(), any<String>()) } returns 0
        dataStore = PreferenceDataStoreFactory.create(produceFile = { temporaryFolder.newFile("credentials.preferences_pb") })
        cipher = FakeSecretCipher()
        repository = KeystoreCredentialRepository(dataStore, cipher)
    }

    @Test
    fun putThenGet_returnsTheSecret() =
        runTest {
            repository.put(ref, Secret("sk-123"))
            assertEquals("sk-123", repository.get(ref)?.reveal())
        }

    @Test
    fun get_returnsNullForUnknownRef() =
        runTest {
            assertNull(repository.get(ref))
        }

    @Test
    fun storedValue_isNotThePlaintext() =
        runTest {
            repository.put(ref, Secret("sk-123"))
            val stored = dataStore.data.first().asMap().values.map { it.toString() }
            assertTrue(stored.isNotEmpty())
            assertTrue(stored.none { it.contains("sk-123") })
        }

    @Test
    fun entryIsBoundToItsRef() =
        runTest {
            repository.put(ref, Secret("sk-123"))
            val stored = dataStore.data.first()[stringPreferencesKey("cred_p1")]!!
            dataStore.edit { it[stringPreferencesKey("cred_other")] = stored }
            assertNull(repository.get(CredentialRef("other")))
        }

    @Test
    fun undecryptableEntry_countsAsMissingAndIsPurged() =
        runTest {
            repository.put(ref, Secret("sk-123"))
            cipher.keyInvalidated = true

            assertNull(repository.get(ref))
            assertFalse(repository.has(ref).first())

            cipher.keyInvalidated = false
            assertNull(repository.get(ref))
        }

    @Test
    fun permanentFailure_isReportedAsInvalidatedAndRemembered_untilANewKeyIsStored() =
        runTest {
            repository.put(ref, Secret("sk-123"))
            cipher.keyInvalidated = true

            assertEquals(CredentialRead.Invalidated, repository.read(ref))
            assertTrue(repository.isInvalidated(ref))

            cipher.keyInvalidated = false
            assertEquals(CredentialRead.Invalidated, repository.read(ref))

            repository.put(ref, Secret("sk-new"))
            assertFalse(repository.isInvalidated(ref))
            assertEquals(CredentialRead.Present(Secret("sk-new")), repository.read(ref))
        }

    @Test
    fun anEntryBoundToAnotherRef_failsItsTagAndCountsAsInvalidated() =
        runTest {
            repository.put(ref, Secret("sk-123"))
            val blob = dataStore.data.first()[stringPreferencesKey("cred_p1")]!!
            dataStore.edit { it[stringPreferencesKey("cred_p2")] = blob }
            val other = CredentialRef("p2")

            assertEquals(CredentialRead.Invalidated, repository.read(other))
            assertEquals("sk-123", repository.get(ref)?.reveal())
        }

    @Test
    fun transientFailure_isUnavailableAndNeverPurgesTheEntry() =
        runTest {
            repository.put(ref, Secret("sk-123"))
            cipher.transientFailure = true

            assertEquals(CredentialRead.Unavailable, repository.read(ref))
            assertNull(repository.get(ref))
            assertTrue(repository.has(ref).first())
            assertFalse(repository.isInvalidated(ref))

            cipher.transientFailure = false
            assertEquals("sk-123", repository.get(ref)?.reveal())
        }

    @Test
    fun deletingAnInvalidatedEntry_forgetsThatItWasInvalidated() =
        runTest {
            repository.put(ref, Secret("sk-123"))
            cipher.keyInvalidated = true
            repository.read(ref)

            repository.delete(ref)

            assertFalse(repository.isInvalidated(ref))
            assertEquals(CredentialRead.Absent, repository.read(ref))
        }

    @Test
    fun corruptEncoding_countsAsMissingAndIsPurged() =
        runTest {
            dataStore.edit { it[stringPreferencesKey("cred_p1")] = "%%% not base64 %%%" }
            assertNull(repository.get(ref))
            assertFalse(repository.has(ref).first())
        }

    @Test
    fun versions_changeWhenTheSecretIsReplacedUnderTheSameRef() =
        runTest {
            repository.put(ref, Secret("key-A"))
            val before = repository.versions().first()

            repository.put(ref, Secret("key-B"))
            val after = repository.versions().first()

            assertEquals(before.keys, after.keys)
            assertNotEquals(before[ref], after[ref])
        }

    @Test
    fun versions_doNotRevealTheSecret() =
        runTest {
            repository.put(ref, Secret("key-A"))
            assertFalse(repository.versions().first().toString().contains("key-A"))
        }

    @Test
    fun delete_removesOnlyThatEntry() =
        runTest {
            repository.put(ref, Secret("a"))
            repository.put(CredentialRef("p2"), Secret("b"))
            repository.delete(ref)
            assertEquals(setOf(CredentialRef("p2")), repository.storedRefs().first())
        }

    @Test
    fun clearAll_removesEverything() =
        runTest {
            repository.put(ref, Secret("a"))
            repository.put(CredentialRef("p2"), Secret("b"))
            repository.clearAll()
            assertEquals(emptySet<CredentialRef>(), repository.storedRefs().first())
        }
}
