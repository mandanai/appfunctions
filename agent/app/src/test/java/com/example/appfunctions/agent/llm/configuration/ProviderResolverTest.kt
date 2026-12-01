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

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.security.TransportPolicy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderResolverTest {
    private val credentials = FakeCredentialRepository()
    private val geminiRef = CredentialRef(ProviderProfile.DEFAULT_GEMINI_ID)

    private fun openAi(
        id: String = "local",
        baseUrl: String? = "http://localhost:11434/v1/",
        withRef: Boolean = false,
    ) = ProviderProfile(
        id = id,
        displayName = "Local $id",
        providerType = LlmProviderName.OPENAI_COMPATIBLE,
        baseUrl = baseUrl,
        credentialRef = CredentialRef(id).takeIf { withRef },
    )

    private fun resolver(
        profiles: FakeProviderProfileRepository = FakeProviderProfileRepository(),
        builtIn: String? = null,
        retail: Boolean = false,
    ) = DefaultProviderResolver(
        profiles,
        credentials,
        BuiltInGeminiKey(builtIn, overridesStored = retail),
        TransportPolicy(cleartextAvailable = true),
    )

    @Test
    fun secretHeaders_areLoadedIntoTheConfiguration() =
        runTest {
            val profile = openAi().copy(secretHeaderNames = setOf("X-Token"))
            credentials.put(profile.secretHeaderRef("X-Token"), Secret("header-value"))

            val result = resolver().resolve(profile)

            val configuration = (result as ProviderResolution.Ready).configuration as ProviderConfiguration.OpenAiCompatible
            assertEquals("header-value", configuration.secretHeaders.getValue("X-Token").reveal())
            assertFalse(configuration.toString().contains("header-value"))
            assertFalse(configuration.profile.toString().contains("header-value"))
        }

    @Test
    fun secretHeaderWithoutAStoredValue_isCredentialMissing() =
        runTest {
            val profile = openAi().copy(secretHeaderNames = setOf("X-Token"), authHeader = AuthHeader.None)

            val result = resolver().resolve(profile)

            assertTrue(result is ProviderResolution.CredentialMissing)
        }

    @Test
    fun profileToString_neverPrintsCustomHeaderValues() {
        val profile = openAi().copy(customHeaders = mapOf("X-Org" to "acme-secret-ish"))

        assertFalse(profile.toString().contains("acme-secret-ish"))
        assertTrue(profile.toString().contains("X-Org"))
    }

    @Test
    fun gemini_withStoredCredential_isReady() =
        runTest {
            credentials.put(geminiRef, Secret("gem-key"))

            val result = resolver().resolve(ProviderProfile.defaultGemini())

            val configuration = (result as ProviderResolution.Ready).configuration as ProviderConfiguration.Gemini
            assertEquals("gem-key", configuration.apiKey.reveal())
        }

    @Test
    fun gemini_withoutCredential_isCredentialMissing() =
        runTest {
            val result = resolver().resolve(ProviderProfile.defaultGemini())

            assertEquals(ProviderResolution.CredentialMissing("Gemini"), result)
            assertEquals(
                "Gemini has no stored credential. Add one in its settings, or pick another model for this conversation.",
                result.failureMessage,
            )
        }

    @Test
    fun builtInGemini_fallsBackToTheKeyBakedIntoTheBuild() =
        runTest {
            val result = resolver(builtIn = "baked").resolve(ProviderProfile.defaultGemini())

            assertEquals("baked", (result as ProviderResolution.Ready).configuration.apiKey?.reveal())
        }

    @Test
    fun retail_bakedKeyWinsOverAStaleStoredKey() =
        runTest {
            credentials.put(geminiRef, Secret("revoked-key-from-an-older-build"))

            val result = resolver(builtIn = "current-baked", retail = true).resolve(ProviderProfile.defaultGemini())

            assertEquals("current-baked", (result as ProviderResolution.Ready).configuration.apiKey?.reveal())
        }

    @Test
    fun retail_bakedKeyAlsoServesTools() =
        runTest {
            credentials.put(geminiRef, Secret("revoked"))

            assertEquals("current-baked", resolver(builtIn = "current-baked", retail = true).geminiCredentialForTools()?.reveal())
        }

    @Test
    fun retail_otherGeminiProfilesStillUseTheirOwnStoredKey() =
        runTest {
            val other = ProviderProfile.defaultGemini().copy(id = "g2", displayName = "G2", credentialRef = CredentialRef("g2"))
            credentials.put(CredentialRef("g2"), Secret("mine"))

            val result = resolver(builtIn = "current-baked", retail = true).resolve(other)

            assertEquals("mine", (result as ProviderResolution.Ready).configuration.apiKey?.reveal())
        }

    @Test
    fun aDuplicatedGeminiProfile_doesNotInheritTheBakedKey() =
        runTest {
            val copy = ProviderProfile.defaultGemini().copy(id = "copy", credentialRef = null)

            assertTrue(resolver(builtIn = "baked").resolve(copy) is ProviderResolution.CredentialMissing)
        }

    @Test
    fun storedCredential_winsOverTheBakedKey() =
        runTest {
            credentials.put(geminiRef, Secret("stored"))

            val result = resolver(builtIn = "baked").resolve(ProviderProfile.defaultGemini())

            assertEquals("stored", (result as ProviderResolution.Ready).configuration.apiKey?.reveal())
        }

    @Test
    fun localOpenAiCompatible_withoutCredential_isReadyWithTheNormalizedUrl() =
        runTest {
            val result = resolver().resolve(openAi())

            val configuration = (result as ProviderResolution.Ready).configuration as ProviderConfiguration.OpenAiCompatible
            assertEquals("http://localhost:11434/v1", configuration.baseUrl)
            assertNull(configuration.apiKey)
        }

    @Test
    fun profileExpectingACredentialThatWasCleared_isCredentialMissing() =
        runTest {
            val profile = openAi(withRef = true)
            val resolver = resolver(FakeProviderProfileRepository(listOf(profile)))
            credentials.put(CredentialRef("local"), Secret("sk"))
            assertTrue(resolver.resolve(profile) is ProviderResolution.Ready)

            credentials.clearAll()

            val result = resolver.resolve(profile)
            assertEquals(ProviderResolution.CredentialMissing("Local local"), result)
            assertEquals(
                "Local local has no stored credential. Add one in its settings, or pick another model for this conversation.",
                result.failureMessage,
            )
        }

    @Test
    fun aSnapshotWhoseProfileWasDeleted_saysSoAndAsksForAnotherModel() =
        runTest {
            val snapshot = openAi(withRef = true)

            val result = resolver().resolve(snapshot)

            assertEquals(ProviderResolution.CredentialMissing("Local local", profileDeleted = true), result)
            assertEquals("Local local was deleted. Pick another model for this conversation.", result.failureMessage)
        }

    @Test
    fun aDeletedProfileThatStillHasItsCredentialKeepsWorking() =
        runTest {
            val snapshot = openAi(withRef = true)
            credentials.put(CredentialRef("local"), Secret("sk"))

            assertTrue(resolver().resolve(snapshot) is ProviderResolution.Ready)
        }

    @Test
    fun aCredentialAddedAfterTheSnapshotWasTakenIsFound() =
        runTest {
            val snapshot = openAi(baseUrl = "http://localhost:11434/v1", withRef = false)
            val resolver = resolver(FakeProviderProfileRepository(listOf(snapshot)))
            assertNull((resolver.resolve(snapshot) as ProviderResolution.Ready).configuration.apiKey)

            credentials.put(CredentialRef(snapshot.id), Secret("added-later"))

            assertEquals("added-later", (resolver.resolve(snapshot) as ProviderResolution.Ready).configuration.apiKey?.reveal())
        }

    @Test
    fun anOpenAiHostSnapshotWithoutARefBecomesReadyOnceItsKeyIsStored() =
        runTest {
            val snapshot = openAi(baseUrl = ProviderProfile.OPENAI_BASE_URL, withRef = false)
            val resolver = resolver(FakeProviderProfileRepository(listOf(snapshot)))
            assertTrue(resolver.resolve(snapshot) is ProviderResolution.CredentialMissing)

            credentials.put(CredentialRef(snapshot.id), Secret("sk-later"))

            assertEquals("sk-later", (resolver.resolve(snapshot) as ProviderResolution.Ready).configuration.apiKey?.reveal())
        }

    @Test
    fun invalidProfile_reportsItsProblemsInsteadOfMissingCredential() =
        runTest {
            val result = resolver().resolve(openAi(baseUrl = "http://example.com/v1"))

            assertTrue(result is ProviderResolution.Invalid)
            assertTrue(result.failureMessage!!.contains("base URL is invalid"))
        }

    @Test
    fun readyConfigurations_listsOnlyUsableProfilesAndFollowsCredentialChanges() =
        runTest {
            val profiles = FakeProviderProfileRepository(listOf(openAi("a"), openAi("b", baseUrl = "ftp://nope")))
            val resolver = resolver(profiles)

            assertEquals(listOf("a"), resolver.readyConfigurations().first().map { it.profile.id })

            credentials.put(geminiRef, Secret("gem"))
            assertEquals(
                listOf(ProviderProfile.DEFAULT_GEMINI_ID, "a"),
                resolver.readyConfigurations().first().map { it.profile.id },
            )
        }

    @Test
    fun profileFor_prefersTheActiveProfileOfThatTypeThenTheFirst() =
        runTest {
            val profiles = FakeProviderProfileRepository(listOf(openAi("a"), openAi("b")), activeId = "b")
            val resolver = resolver(profiles)

            assertEquals("b", resolver.profileFor(LlmProviderName.OPENAI_COMPATIBLE)?.id)
            assertEquals(ProviderProfile.DEFAULT_GEMINI_ID, resolver.profileFor(LlmProviderName.GEMINI)?.id)

            profiles.setActive(ProviderProfile.DEFAULT_GEMINI_ID)
            assertEquals("a", resolver.profileFor(LlmProviderName.OPENAI_COMPATIBLE)?.id)
        }

    @Test
    fun geminiCredentialForTools_prefersTheActiveGeminiProfileThenAnyGeminiThenTheBakedKey() =
        runTest {
            val second = ProviderProfile.defaultGemini().copy(id = "g2", displayName = "G2", credentialRef = CredentialRef("g2"))
            val profiles = FakeProviderProfileRepository(listOf(second), activeId = "g2")
            val resolver = resolver(profiles, builtIn = "baked")

            assertEquals("baked", resolver.geminiCredentialForTools()?.reveal())

            credentials.put(geminiRef, Secret("built-in"))
            assertEquals("built-in", resolver.geminiCredentialForTools()?.reveal())

            credentials.put(CredentialRef("g2"), Secret("second"))
            assertEquals("second", resolver.geminiCredentialForTools()?.reveal())
        }

    @Test
    fun geminiCredentialForTools_isNullWithoutAnyKey() =
        runTest {
            assertNull(resolver().geminiCredentialForTools())
        }

    @Test
    fun credentialFor_findsTheStoredKeyBySnapshotRefOrProfileIdAndTheBakedKeyForTheBuiltIn() =
        runTest {
            val resolver = resolver(builtIn = "baked")
            assertEquals("baked", resolver.credentialFor(ProviderProfile.defaultGemini())?.reveal())
            assertNull(resolver.credentialFor(openAi()))

            credentials.put(CredentialRef("local"), Secret("stored"))
            assertEquals("stored", resolver.credentialFor(openAi())?.reveal())
            assertEquals("stored", resolver.credentialFor(openAi(withRef = true))?.reveal())
        }

    @Test
    fun readyProfileFor_prefersTheActiveProfileButSkipsOnesThatCannotBeUsed() =
        runTest {
            val work = ProviderProfile.defaultGemini().copy(id = "work", displayName = "Work Gemini", credentialRef = CredentialRef("work"))
            val profiles = FakeProviderProfileRepository(listOf(work), activeId = "work")
            val resolver = resolver(profiles)

            // Neither Gemini profile has a key yet.
            assertNull(resolver.readyProfileFor(LlmProviderName.GEMINI))

            credentials.put(geminiRef, Secret("built-in-key"))
            assertEquals(ProviderProfile.DEFAULT_GEMINI_ID, resolver.readyProfileFor(LlmProviderName.GEMINI)?.id)

            credentials.put(CredentialRef("work"), Secret("work-key"))
            assertEquals("work", resolver.readyProfileFor(LlmProviderName.GEMINI)?.id)
        }

    @Test
    fun configurationToString_neverShowsTheSecret() {
        val gemini = ProviderConfiguration.Gemini(ProviderProfile.defaultGemini(), Secret("sk-super-secret"))
        val openAi = ProviderConfiguration.OpenAiCompatible(openAi(), "http://localhost:11434/v1", Secret("sk-super-secret"))

        assertFalse(gemini.toString().contains("sk-super-secret"))
        assertFalse(openAi.toString().contains("sk-super-secret"))
        assertTrue(gemini.toString().contains("****"))
    }

    @Test
    fun aThreadSnapshotWithAnOldAddress_isEndpointChanged_andTheLiveCredentialIsNotUsedForIt() =
        runTest {
            val saved = openAi(baseUrl = "https://gw-new.example/v1")
            val snapshot = saved.copy(baseUrl = "https://gw-old.example/v1")
            credentials.put(CredentialRef("local"), Secret("key-for-the-new-address"))
            val resolver = resolver(FakeProviderProfileRepository(listOf(saved)))

            val result = resolver.resolve(snapshot)

            assertEquals(ProviderResolution.EndpointChanged("Local local"), result)
            assertTrue(result.failureMessage.orEmpty().contains("Pick the model again"))
        }

    @Test
    fun aDifferentPathOnTheSameHost_countsAsAnotherEndpoint() =
        runTest {
            val saved = openAi(baseUrl = "https://gw.example/tenant-a/v1")
            credentials.put(CredentialRef("local"), Secret("tenant-a-key"))
            val resolver = resolver(FakeProviderProfileRepository(listOf(saved)))

            val result = resolver.resolve(saved.copy(baseUrl = "https://gw.example/tenant-b/v1"))

            assertTrue(result is ProviderResolution.EndpointChanged)
        }

    @Test
    fun caseAndTrailingSlashDifferences_doNotCountAsAChangedEndpoint() =
        runTest {
            val saved = openAi(baseUrl = "https://gw.example/v1")
            credentials.put(CredentialRef("local"), Secret("gw-key"))
            val resolver = resolver(FakeProviderProfileRepository(listOf(saved)))

            val result = resolver.resolve(saved.copy(baseUrl = "https://GW.example/v1/"))

            assertTrue(result is ProviderResolution.Ready)
        }
}
