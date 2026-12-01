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
package com.example.appfunctions.agent.data

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.appfunctions.agent.data.security.FakeSecretCipher
import com.example.appfunctions.agent.data.security.KeystoreCredentialRepository
import com.example.appfunctions.agent.llm.configuration.AuthHeader
import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ProviderProfileJson
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.configuration.secretHeaderRef
import com.example.appfunctions.agent.security.TransportPolicy
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStoreProviderProfileRepositoryTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private lateinit var settings: DataStore<Preferences>
    private lateinit var cipher: FakeSecretCipher
    private lateinit var credentials: KeystoreCredentialRepository
    private lateinit var repository: DataStoreProviderProfileRepository

    private val geminiRef = CredentialRef(ProviderProfile.DEFAULT_GEMINI_ID)
    private val openAiRef = CredentialRef(ProviderProfile.DEFAULT_OPENAI_COMPATIBLE_ID)

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any<String>(), any<String>()) } returns 0
        settings = PreferenceDataStoreFactory.create(produceFile = { temporaryFolder.newFile("settings.preferences_pb") })
        cipher = FakeSecretCipher()
        credentials =
            KeystoreCredentialRepository(
                PreferenceDataStoreFactory.create(produceFile = { temporaryFolder.newFile("credentials.preferences_pb") }),
                cipher,
            )
        repository = DataStoreProviderProfileRepository(settings, credentials, LegacyProviderSettingsMigration(settings, credentials))
    }

    private fun openAiProfile(
        id: String = "p1",
        name: String = "Local",
    ) = ProviderProfile(
        id = id,
        displayName = name,
        providerType = LlmProviderName.OPENAI_COMPATIBLE,
        baseUrl = "http://localhost:11434/v1",
        modelId = "llama",
        credentialRef = CredentialRef(id),
    )

    @Test
    fun freshInstall_hasOnlyTheBuiltInGeminiProfileAndItIsActive() =
        runTest {
            assertEquals(listOf(ProviderProfile.defaultGemini()), repository.profiles.first())
            assertEquals(ProviderProfile.defaultGemini(), repository.activeProfile.first())
        }

    @Test
    fun upsert_addsThenReplaces() =
        runTest {
            repository.upsert(openAiProfile())
            repository.upsert(openAiProfile().copy(modelId = "other"))

            val all = repository.profiles.first()
            assertEquals(listOf(ProviderProfile.DEFAULT_GEMINI_ID, "p1"), all.map { it.id })
            assertEquals("other", repository.get("p1")?.modelId)
        }

    @Test
    fun upsert_canEditTheBuiltInProfile() =
        runTest {
            repository.upsert(ProviderProfile.defaultGemini().copy(temperature = 0.3))
            assertEquals(0.3, repository.get(ProviderProfile.DEFAULT_GEMINI_ID)?.temperature)
        }

    @Test
    fun duplicate_copiesSettingsWithoutCredentialAndPicksAFreshName() =
        runTest {
            repository.upsert(openAiProfile())
            credentials.put(CredentialRef("p1"), Secret("secret"))

            val first = repository.duplicate("p1")!!
            val second = repository.duplicate("p1")!!

            assertNotEquals("p1", first.id)
            assertEquals("Local (copy)", first.displayName)
            assertEquals("Local (copy 2)", second.displayName)
            assertNull(first.credentialRef)
            assertEquals("llama", first.modelId)
            assertNull(credentials.get(CredentialRef(first.id)))
        }

    @Test
    fun duplicate_unknownIdReturnsNull() =
        runTest {
            assertNull(repository.duplicate("missing"))
        }

    @Test
    fun delete_removesProfileAndItsCredential() =
        runTest {
            repository.upsert(openAiProfile())
            credentials.put(CredentialRef("p1"), Secret("secret"))

            assertTrue(repository.delete("p1"))

            assertNull(repository.get("p1"))
            assertNull(credentials.get(CredentialRef("p1")))
        }

    @Test
    fun delete_alsoRemovesTheValuesOfItsSecretHeaders() =
        runTest {
            val profile = openAiProfile().copy(secretHeaderNames = setOf("X-Token", "X-Tenant"))
            repository.upsert(profile)
            credentials.put(profile.secretHeaderRef("X-Token"), Secret("a"))
            credentials.put(profile.secretHeaderRef("X-Tenant"), Secret("b"))

            assertTrue(repository.delete("p1"))

            assertNull(credentials.get(profile.secretHeaderRef("X-Token")))
            assertNull(credentials.get(profile.secretHeaderRef("X-Tenant")))
        }

    @Test
    fun delete_refusesTheBuiltInProfileAndUnknownIds() =
        runTest {
            credentials.put(geminiRef, Secret("secret"))

            assertFalse(repository.delete(ProviderProfile.DEFAULT_GEMINI_ID))
            assertFalse(repository.delete("missing"))

            assertEquals("secret", credentials.get(geminiRef)?.reveal())
            assertNotNull(repository.get(ProviderProfile.DEFAULT_GEMINI_ID))
        }

    @Test
    fun delete_ofTheActiveProfileFallsBackToTheBuiltIn() =
        runTest {
            repository.upsert(openAiProfile())
            repository.setActive("p1")
            assertEquals("p1", repository.activeProfile.first().id)

            repository.delete("p1")

            assertEquals(ProviderProfile.DEFAULT_GEMINI_ID, repository.activeProfile.first().id)
        }

    @Test
    fun setActive_ignoresUnknownIds() =
        runTest {
            repository.setActive("missing")
            assertEquals(ProviderProfile.DEFAULT_GEMINI_ID, repository.activeProfile.first().id)
        }

    @Test
    fun restoreDefaultGemini_resetsSettingsKeepsCredentialAndActivates() =
        runTest {
            repository.upsert(ProviderProfile.defaultGemini().copy(displayName = "Mine", temperature = 0.9))
            repository.upsert(openAiProfile())
            repository.setActive("p1")
            credentials.put(geminiRef, Secret("secret"))

            repository.restoreDefaultGemini()

            assertEquals(ProviderProfile.defaultGemini(), repository.get(ProviderProfile.DEFAULT_GEMINI_ID))
            assertEquals(ProviderProfile.DEFAULT_GEMINI_ID, repository.activeProfile.first().id)
            assertEquals("secret", credentials.get(geminiRef)?.reveal())
            assertNotNull(repository.get("p1"))
        }

    @Test
    fun corruptStoredProfiles_readAsJustTheBuiltIn() =
        runTest {
            settings.edit { it[ProviderProfileKeys.PROFILES] = "{ not json" }
            assertEquals(listOf(ProviderProfile.defaultGemini()), repository.profiles.first())
        }

    @Test
    fun legacySettings_moveToProfilesAndCredentialsAndPlaintextIsRemoved() =
        runTest {
            settings.edit {
                it[stringPreferencesKey("gemini_api_key")] = "gem-key"
                it[stringPreferencesKey("openai_api_key")] = "oa-key"
                it[stringPreferencesKey("openai_base_url")] = "https://example.com/v1"
                it[stringPreferencesKey("openai_default_model")] = "my-model"
                it[stringPreferencesKey("selected_provider")] = "OPENAI_COMPATIBLE"
            }

            val profiles = repository.profiles.first()

            assertEquals(listOf(ProviderProfile.DEFAULT_GEMINI_ID, ProviderProfile.DEFAULT_OPENAI_COMPATIBLE_ID), profiles.map { it.id })
            val openAi = profiles.last()
            assertEquals("https://example.com/v1", openAi.baseUrl)
            assertEquals("my-model", openAi.modelId)
            assertEquals(openAiRef, openAi.credentialRef)
            assertEquals(ProviderProfile.DEFAULT_OPENAI_COMPATIBLE_ID, repository.activeProfile.first().id)
            assertEquals("gem-key", credentials.get(geminiRef)?.reveal())
            assertEquals("oa-key", credentials.get(openAiRef)?.reveal())

            val remaining = settings.data.first().asMap().keys.map { it.name }
            assertTrue(remaining.none { it in LEGACY_KEYS })
            assertFalse(settings.data.first().asMap().values.any { it.toString().contains("gem-key") || it.toString().contains("oa-key") })
        }

    @Test
    fun legacySettings_withoutOpenAiOrSelectionYieldOnlyGemini() =
        runTest {
            settings.edit { it[stringPreferencesKey("gemini_api_key")] = "gem-key" }

            assertEquals(listOf(ProviderProfile.DEFAULT_GEMINI_ID), repository.profiles.first().map { it.id })
            assertEquals(ProviderProfile.DEFAULT_GEMINI_ID, repository.activeProfile.first().id)
            assertEquals("gem-key", credentials.get(geminiRef)?.reveal())
            assertNull(credentials.get(openAiRef))
        }

    @Test
    fun legacyMigration_isIdempotentAndNeverOverwritesLaterEdits() =
        runTest {
            settings.edit { it[stringPreferencesKey("gemini_api_key")] = "gem-key" }
            repository.profiles.first()
            credentials.put(geminiRef, Secret("changed-by-user"))
            repository.upsert(openAiProfile())

            val again = DataStoreProviderProfileRepository(settings, credentials, LegacyProviderSettingsMigration(settings, credentials))

            assertEquals(listOf(ProviderProfile.DEFAULT_GEMINI_ID, "p1"), again.profiles.first().map { it.id })
            assertEquals("changed-by-user", credentials.get(geminiRef)?.reveal())
        }

    @Test
    fun legacyMigration_secondRunAfterInterruptedFirstRunRecoversSecrets() =
        runTest {
            settings.edit { it[stringPreferencesKey("openai_api_key")] = "oa-key" }
            // A first run that stored the secret but died before the settings edit leaves the plaintext in place.
            credentials.put(openAiRef, Secret("oa-key"))

            assertEquals(2, repository.profiles.first().size)
            assertEquals("oa-key", credentials.get(openAiRef)?.reveal())
            assertTrue(settings.data.first().asMap().keys.none { it.name in LEGACY_KEYS })
        }

    @Test
    fun legacyMigration_keepsThePlaintextWhenTheStoredKeyCannotBeReadBack() =
        runTest {
            settings.edit { it[stringPreferencesKey("gemini_api_key")] = "gem-key" }
            cipher.keyInvalidated = true

            assertEquals(listOf(ProviderProfile.DEFAULT_GEMINI_ID), repository.profiles.first().map { it.id })

            val untouched = settings.data.first()
            assertEquals("gem-key", untouched[stringPreferencesKey("gemini_api_key")])
            assertNull(untouched[ProviderProfileKeys.PROFILES])

            cipher.keyInvalidated = false
            repository.profiles.first()

            assertEquals("gem-key", credentials.get(geminiRef)?.reveal())
            assertNull(settings.data.first()[stringPreferencesKey("gemini_api_key")])
        }

    @Test
    fun legacyMigration_keepsThePlaintextWhenTheKeystoreCannotEncrypt() =
        runTest {
            settings.edit { it[stringPreferencesKey("openai_api_key")] = "oa-key" }
            cipher.encryptFails = true

            repository.profiles.first()

            assertEquals("oa-key", settings.data.first()[stringPreferencesKey("openai_api_key")])
            assertNull(settings.data.first()[ProviderProfileKeys.PROFILES])

            cipher.encryptFails = false
            assertEquals(2, repository.profiles.first().size)
            assertEquals("oa-key", credentials.get(openAiRef)?.reveal())
        }

    private companion object {
        val LEGACY_KEYS = setOf("gemini_api_key", "openai_api_key", "openai_base_url", "openai_default_model", "selected_provider")
    }

    @Test
    fun storedKeylessProfiles_becomeExplicitNoAuth_andLoopbackHttpOptsIn_onceInADebugBuild() =
        runTest {
            val legacy = openAiProfile(id = "legacy", name = "Legacy").copy(credentialRef = null)
            val keyed = openAiProfile(id = "keyed", name = "Keyed").copy(credentialRef = CredentialRef("keyed"))
            credentials.put(CredentialRef("keyed"), Secret("k"))
            settings.edit {
                it[ProviderProfileKeys.PROFILES] =
                    ProviderProfileJson.encodeToString(
                        listOf(ProviderProfile.defaultGemini(), legacy, keyed),
                    )
            }
            val dev = TransportPolicy(cleartextAvailable = true)
            val upgrading =
                DataStoreProviderProfileRepository(settings, credentials, LegacyProviderSettingsMigration(settings, credentials, dev))

            val profiles = upgrading.profiles.first().associateBy { it.id }

            assertEquals(AuthHeader.None, profiles.getValue("legacy").authHeader)
            assertEquals(true, profiles.getValue("legacy").allowCleartextHttp)
            assertEquals(AuthHeader.Bearer, profiles.getValue("keyed").authHeader)
        }

    @Test
    fun theCleartextOptIn_waitsForABuildThatAllowsIt() =
        runTest {
            settings.edit {
                it[ProviderProfileKeys.PROFILES] =
                    ProviderProfileJson.encodeToString(
                        listOf(ProviderProfile.defaultGemini(), openAiProfile().copy(credentialRef = null)),
                    )
            }
            val release =
                DataStoreProviderProfileRepository(settings, credentials, LegacyProviderSettingsMigration(settings, credentials))
            assertEquals(false, release.get("p1")?.allowCleartextHttp)
            assertEquals(AuthHeader.None, release.get("p1")?.authHeader)

            val dev =
                DataStoreProviderProfileRepository(
                    settings,
                    credentials,
                    LegacyProviderSettingsMigration(settings, credentials, TransportPolicy(cleartextAvailable = true)),
                )
            assertEquals(true, dev.get("p1")?.allowCleartextHttp)
        }

    @Test
    fun storedCredentialLikePlainHeaders_moveIntoEncryptedSecretHeaders() =
        runTest {
            val stored =
                openAiProfile(id = "gw", name = "Gateway")
                    .copy(customHeaders = mapOf("X-Access-Token" to "tok-1234567", "X-Org" to "acme"))
            settings.edit {
                it[ProviderProfileKeys.PROFILES] =
                    ProviderProfileJson.encodeToString(
                        listOf(ProviderProfile.defaultGemini(), stored),
                    )
            }

            val migrated = repository.profiles.first().single { it.id == "gw" }

            assertEquals(mapOf("X-Org" to "acme"), migrated.customHeaders)
            assertEquals(setOf("X-Access-Token"), migrated.secretHeaderNames)
            assertEquals("tok-1234567", credentials.get(migrated.secretHeaderRef("X-Access-Token"))?.reveal())
            assertFalse(settings.data.first().asMap().values.any { it.toString().contains("tok-1234567") })
        }

    @Test
    fun aCredentialLikePlainHeader_thatCannotBeStored_staysForTheNextAttempt() =
        runTest {
            val stored = openAiProfile(id = "gw", name = "Gateway").copy(customHeaders = mapOf("X-Access-Token" to "tok-1234567"))
            settings.edit {
                it[ProviderProfileKeys.PROFILES] =
                    ProviderProfileJson.encodeToString(
                        listOf(ProviderProfile.defaultGemini(), stored),
                    )
            }
            cipher.encryptFails = true

            val first = repository.profiles.first().single { it.id == "gw" }
            cipher.encryptFails = false
            val retried = DataStoreProviderProfileRepository(settings, credentials, LegacyProviderSettingsMigration(settings, credentials))
            val second = retried.profiles.first().single { it.id == "gw" }

            assertEquals(mapOf("X-Access-Token" to "tok-1234567"), first.customHeaders)
            assertEquals(emptyMap<String, String>(), second.customHeaders)
            assertEquals(setOf("X-Access-Token"), second.secretHeaderNames)
        }

    @Test
    fun leftoverPlaintextKey_afterProfilesExist_isMovedWhenNoCredentialIsStored() =
        runTest {
            settings.edit {
                it[ProviderProfileKeys.PROFILES] = ProviderProfileJson.encodeToString(listOf(ProviderProfile.defaultGemini()))
                it[stringPreferencesKey("gemini_api_key")] = "old-plaintext-key"
            }

            repository.profiles.first()

            assertEquals("old-plaintext-key", credentials.get(geminiRef)?.reveal())
            assertNull(settings.data.first()[stringPreferencesKey("gemini_api_key")])
        }

    @Test
    fun leftoverPlaintextKey_isDroppedWithoutOverwritingACredentialStoredSince() =
        runTest {
            credentials.put(geminiRef, Secret("rotated-key"))
            settings.edit {
                it[ProviderProfileKeys.PROFILES] = ProviderProfileJson.encodeToString(listOf(ProviderProfile.defaultGemini()))
                it[stringPreferencesKey("gemini_api_key")] = "old-plaintext-key"
            }

            repository.profiles.first()

            assertEquals("rotated-key", credentials.get(geminiRef)?.reveal())
            assertNull(settings.data.first()[stringPreferencesKey("gemini_api_key")])
        }

    @Test
    fun leftoverPlaintextKey_staysAndIsRetried_whileTheKeystoreCannotEncrypt() =
        runTest {
            settings.edit {
                it[ProviderProfileKeys.PROFILES] = ProviderProfileJson.encodeToString(listOf(ProviderProfile.defaultGemini()))
                it[stringPreferencesKey("gemini_api_key")] = "old-plaintext-key"
            }
            cipher.encryptFails = true

            repository.profiles.first()
            assertEquals("old-plaintext-key", settings.data.first()[stringPreferencesKey("gemini_api_key")])

            cipher.encryptFails = false
            repository.profiles.first()

            assertEquals("old-plaintext-key", credentials.get(geminiRef)?.reveal())
            assertNull(settings.data.first()[stringPreferencesKey("gemini_api_key")])
        }
}
