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
package com.example.appfunctions.agent.domain.providers

import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.FakeLlmProvider
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.llm.configuration.AuthHeader
import com.example.appfunctions.agent.llm.configuration.BuiltInGeminiKey
import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.DefaultProviderResolver
import com.example.appfunctions.agent.llm.configuration.FakeCredentialRepository
import com.example.appfunctions.agent.llm.configuration.FakeProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.ProfileProblem
import com.example.appfunctions.agent.llm.configuration.ProviderConfiguration
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.configuration.secretHeaderRef
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.security.TransportPolicy
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManageProviderProfilesUseCaseTest {
    private val profiles = FakeProviderProfileRepository()
    private val credentials = FakeCredentialRepository()
    private val factory: LlmProviderFactory = mockk()
    private val geminiRef = CredentialRef(ProviderProfile.DEFAULT_GEMINI_ID)

    private val local =
        ProviderProfile(
            id = "local",
            displayName = "Local",
            providerType = LlmProviderName.OPENAI_COMPATIBLE,
            baseUrl = "http://localhost:11434/v1/",
            authHeader = AuthHeader.None,
            allowCleartextHttp = true,
        )

    private val devPolicy = TransportPolicy(cleartextAvailable = true)

    private fun useCase(builtIn: BuiltInGeminiKey = BuiltInGeminiKey(null)) =
        ManageProviderProfilesUseCase(
            profiles,
            credentials,
            DefaultProviderResolver(profiles, credentials, builtIn, devPolicy),
            factory,
            builtIn,
            devPolicy,
        )

    @Test
    fun newDraft_isAnUnsavedProfileWithAFreshIdAndAUniqueName() =
        runTest {
            val first = useCase().newDraft(LlmProviderName.OPENAI_COMPATIBLE)
            profiles.upsert(first)
            val second = useCase().newDraft(LlmProviderName.OPENAI_COMPATIBLE)

            assertEquals("OpenAI-compatible", first.displayName)
            assertEquals("OpenAI-compatible 2", second.displayName)
            assertNotEquals(first.id, second.id)
            assertEquals(ProviderProfile.OPENAI_BASE_URL, first.baseUrl)
            assertNull(useCase().newDraft(LlmProviderName.GEMINI).baseUrl)
            assertEquals("Gemini 2", useCase().newDraft(LlmProviderName.GEMINI).displayName)
        }

    @Test
    fun save_withANewSecret_storesItUnderTheProfileIdAndPointsTheProfileAtIt() =
        runTest {
            useCase().save(local, newSecret = Secret("sk-new"))

            assertEquals("sk-new", credentials.get(CredentialRef("local"))?.reveal())
            assertEquals(CredentialRef("local"), profiles.get("local")?.credentialRef)
        }

    @Test
    fun save_withoutChangingTheCredential_leavesItAlone() =
        runTest {
            credentials.put(CredentialRef("local"), Secret("sk-old"))

            useCase().save(local.copy(displayName = "Renamed"))

            assertEquals("sk-old", credentials.get(CredentialRef("local"))?.reveal())
            assertEquals("Renamed", profiles.get("local")?.displayName)
            assertEquals(1, credentials.putCount)
        }

    @Test
    fun save_storesReplacedSecretHeadersUnderTheirOwnRefsAndKeepsTheRest() =
        runTest {
            val withHeaders = local.copy(secretHeaderNames = setOf("X-Token", "X-Tenant"))
            credentials.put(withHeaders.secretHeaderRef("X-Tenant"), Secret("tenant-old"))

            useCase().save(withHeaders, headerSecrets = mapOf("X-Token" to SecretEdit.Replace(Secret("token-new"))))

            assertEquals("token-new", credentials.get(withHeaders.secretHeaderRef("X-Token"))?.reveal())
            assertEquals("tenant-old", credentials.get(withHeaders.secretHeaderRef("X-Tenant"))?.reveal())
            assertEquals(setOf("X-Token", "X-Tenant"), profiles.get("local")?.secretHeaderNames)
        }

    @Test
    fun save_clearsASecretHeaderValue() =
        runTest {
            val withHeaders = local.copy(secretHeaderNames = setOf("X-Token"))
            credentials.put(withHeaders.secretHeaderRef("X-Token"), Secret("token-old"))

            useCase().save(withHeaders, headerSecrets = mapOf("X-Token" to SecretEdit.Clear))

            assertNull(credentials.get(withHeaders.secretHeaderRef("X-Token")))
        }

    @Test
    fun save_removesTheValueOfASecretHeaderTheProfileNoLongerLists() =
        runTest {
            val before = local.copy(secretHeaderNames = setOf("X-Token", "X-Gone"))
            profiles.upsert(before)
            credentials.put(before.secretHeaderRef("X-Token"), Secret("kept"))
            credentials.put(before.secretHeaderRef("X-Gone"), Secret("orphan"))

            useCase().save(before.copy(secretHeaderNames = setOf("x-token")))

            assertEquals("kept", credentials.get(before.secretHeaderRef("X-Token"))?.reveal())
            assertNull(credentials.get(before.secretHeaderRef("X-Gone")))
        }

    @Test
    fun listModels_usesTypedHeaderSecretsOfAnUnsavedDraft() =
        runTest {
            val draft = local.copy(secretHeaderNames = setOf("X-Token"))
            val configuration = slot<ProviderConfiguration>()
            val provider = FakeLlmProvider()
            every { factory.create(capture(configuration)) } returns provider

            useCase().listModels(draft, typedSecret = null, headerSecrets = mapOf("X-Token" to SecretEdit.Replace(Secret("typed"))))

            val openAi = configuration.captured as ProviderConfiguration.OpenAiCompatible
            assertEquals("typed", openAi.secretHeaders.getValue("X-Token").reveal())
            assertNull(credentials.get(draft.secretHeaderRef("X-Token")))
        }

    @Test
    fun listModels_withASecretHeaderThatHasNoValue_isInvalidAndMakesNoRequest() =
        runTest {
            val draft = local.copy(secretHeaderNames = setOf("X-Token"))

            val outcome = useCase().listModels(draft, typedSecret = null)

            assertEquals(ModelListOutcome.Invalid(listOf(ProfileProblem.MissingSecretHeader("X-Token"))), outcome)
            verify(exactly = 0) { factory.create(any()) }
        }

    @Test
    fun observeItems_showsTheLastTestOnlyWhileTheProfileAndItsCredentialsAreAsTested() =
        runTest {
            val results = ConnectionTestResultStore()
            val resolver = DefaultProviderResolver(profiles, credentials, BuiltInGeminiKey(null), devPolicy)
            val useCase =
                ManageProviderProfilesUseCase(profiles, credentials, resolver, factory, BuiltInGeminiKey(null), devPolicy, results)
            profiles.upsert(local)
            val report = DiagnosticsReport(DiagnosticScope.CHECK, "m", emptyList(), null, ObservedFacts())

            assertNull(useCase.observeItems().first().single { it.profile.id == "local" }.lastTest)

            useCase.recordDiagnostics(local, report, nowMillis = 1_000)
            val summary = useCase.observeItems().first().single { it.profile.id == "local" }.lastTest
            assertEquals(ConnectionTestSummary(TestOutcome.PASSED, DiagnosticScope.CHECK, 1_000), summary)

            credentials.put(CredentialRef("local"), Secret("new-key"))
            assertNull(useCase.observeItems().first().single { it.profile.id == "local" }.lastTest)

            useCase.recordDiagnostics(local, report, nowMillis = 2_000)
            profiles.upsert(local.copy(modelId = "other"))
            assertNull(useCase.observeItems().first().single { it.profile.id == "local" }.lastTest)
        }

    @Test
    fun deleting_forgetsTheLastTest() =
        runTest {
            val results = ConnectionTestResultStore()
            val resolver = DefaultProviderResolver(profiles, credentials, BuiltInGeminiKey(null), devPolicy)
            val useCase =
                ManageProviderProfilesUseCase(profiles, credentials, resolver, factory, BuiltInGeminiKey(null), devPolicy, results)
            profiles.upsert(local)
            useCase.recordDiagnostics(local, DiagnosticsReport(DiagnosticScope.CHECK, "m", emptyList(), null, ObservedFacts()))

            useCase.delete("local")

            assertNull(results.summaryFor(local, emptyMap()))
        }

    @Test
    fun save_withClearCredential_removesItAndDropsTheReference() =
        runTest {
            credentials.put(CredentialRef("local"), Secret("sk-old"))

            useCase().save(local.copy(credentialRef = CredentialRef("local")), clearCredential = true)

            assertNull(credentials.get(CredentialRef("local")))
            assertNull(profiles.get("local")?.credentialRef)
        }

    @Test
    fun save_clearingTheBuiltInProfilesCredential_keepsItsReferenceSoItReadsAsMissing() =
        runTest {
            credentials.put(geminiRef, Secret("key"))

            useCase().save(ProviderProfile.defaultGemini(), clearCredential = true)

            assertNull(credentials.get(geminiRef))
            assertEquals(geminiRef, profiles.get(ProviderProfile.DEFAULT_GEMINI_ID)?.credentialRef)
            assertEquals(ProfileStatus.CREDENTIAL_MISSING, useCase().observeItems().first().first().status)
        }

    @Test
    fun credentialState_saysWhereTheCredentialComesFromWithoutRevealingIt() =
        runTest {
            val gemini = ProviderProfile.defaultGemini()
            assertEquals(CredentialState.NONE, useCase().credentialState(gemini))

            credentials.put(geminiRef, Secret("key"))
            assertEquals(CredentialState.STORED, useCase().credentialState(gemini))

            val retail = BuiltInGeminiKey("baked", overridesStored = true)
            assertEquals(CredentialState.PROVIDED_BY_BUILD, useCase(retail).credentialState(gemini))
            assertEquals(CredentialState.NONE, useCase(retail).credentialState(local))
        }

    @Test
    fun observeItems_reportsStatusAndTheActiveProfile_andFollowsCredentialChanges() =
        runTest {
            profiles.upsert(local)
            profiles.setActive("local")

            val before = useCase().observeItems().first().associateBy { it.profile.id }
            assertEquals(ProfileStatus.CREDENTIAL_MISSING, before.getValue(ProviderProfile.DEFAULT_GEMINI_ID).status)
            assertEquals(ProfileStatus.READY, before.getValue("local").status)
            assertTrue(before.getValue("local").isActive)
            assertFalse(before.getValue(ProviderProfile.DEFAULT_GEMINI_ID).isActive)

            credentials.put(geminiRef, Secret("key"))

            assertEquals(ProfileStatus.READY, useCase().observeItems().first().first { it.profile.isBuiltIn }.status)
        }

    @Test
    fun delete_refusesTheBuiltInProfile_andRemovesOthers() =
        runTest {
            profiles.upsert(local)

            assertFalse(useCase().delete(ProviderProfile.DEFAULT_GEMINI_ID))
            assertTrue(useCase().delete("local"))
            assertNull(profiles.get("local"))
        }

    @Test
    fun listModels_ofAnInvalidDraft_makesNoRequest() =
        runTest {
            val outcome = useCase().listModels(local.copy(baseUrl = "http://example.com/v1"), typedSecret = null)

            assertTrue(outcome is ModelListOutcome.Invalid)
            verify(exactly = 0) { factory.create(any()) }
        }

    @Test
    fun listModels_usesTheTypedSecretInsteadOfTheStoredOne() =
        runTest {
            credentials.put(CredentialRef("local"), Secret("stored"))
            val configuration = slot<ProviderConfiguration>()
            every {
                factory.create(
                    capture(configuration),
                )
            } returns FakeLlmProvider()

            val outcome = useCase().listModels(local, typedSecret = Secret("typed"))

            assertEquals(ModelListOutcome.Loaded(emptyList()), outcome)
            assertEquals("typed", configuration.captured.apiKey?.reveal())
            assertEquals("http://localhost:11434/v1", (configuration.captured as ProviderConfiguration.OpenAiCompatible).baseUrl)
            assertEquals("stored", credentials.get(CredentialRef("local"))?.reveal())
        }

    @Test
    fun listModels_fallsBackToTheStoredSecret() =
        runTest {
            credentials.put(geminiRef, Secret("stored-gemini"))
            val configuration = slot<ProviderConfiguration>()
            every { factory.create(capture(configuration)) } returns FakeLlmProvider()

            useCase().listModels(ProviderProfile.defaultGemini(), typedSecret = null)

            assertTrue(configuration.captured is ProviderConfiguration.Gemini)
            assertEquals("stored-gemini", configuration.captured.apiKey?.reveal())
        }

    @Test
    fun listModels_ofGeminiWithoutAnyKey_isInvalidForWantingACredential() =
        runTest {
            val outcome = useCase().listModels(ProviderProfile.defaultGemini(), typedSecret = null)

            assertEquals(ModelListOutcome.Invalid(listOf(ProfileProblem.MissingCredential)), outcome)
        }

    @Test
    fun listModels_reportsAServerFailure() =
        runTest {
            val provider = FakeLlmProvider().apply { modelsResult = ModelDiscoveryResult.Failure(LlmError.Authentication("bad key")) }
            every { factory.create(any()) } returns provider

            val outcome = useCase().listModels(local, typedSecret = null)

            assertEquals(ModelListOutcome.Failed(LlmError.Authentication("bad key")), outcome)
        }

    @Test
    fun duplicate_copiesTheProfileWithoutItsCredential() =
        runTest {
            profiles.upsert(local.copy(credentialRef = CredentialRef("local")))
            credentials.put(CredentialRef("local"), Secret("sk"))

            val copy = useCase().duplicate("local")

            assertNotNull(copy)
            assertNull(copy?.credentialRef)
            assertNull(credentials.get(CredentialRef(copy!!.id)))
        }

    @Test
    fun clearAllCredentials_removesEveryKeyButNoProfile() =
        runTest {
            profiles.upsert(local)
            credentials.put(geminiRef, Secret("a"))
            credentials.put(CredentialRef("local"), Secret("b"))

            useCase().clearAllCredentials()

            assertEquals(emptySet<CredentialRef>(), credentials.storedRefs().first())
            assertEquals(2, profiles.profiles.first().size)
        }

    private val gateway =
        local.copy(
            id = "gw",
            displayName = "Gateway",
            baseUrl = "https://gw-one.example/v1",
            authHeader = AuthHeader.Bearer,
            allowCleartextHttp = false,
            secretHeaderNames = setOf("X-Org"),
        )

    @Test
    fun save_changingTheBaseUrl_dropsTheStoredCredentialAndSecretHeaders() =
        runTest {
            profiles.upsert(gateway)
            credentials.put(CredentialRef("gw"), Secret("key-for-one"))
            credentials.put(gateway.secretHeaderRef("X-Org"), Secret("org-for-one"))

            useCase().save(gateway.copy(baseUrl = "https://gw-two.example/v1"))

            assertNull(credentials.get(CredentialRef("gw")))
            assertNull(credentials.get(gateway.secretHeaderRef("X-Org")))
            assertNull(profiles.get("gw")?.credentialRef)
        }

    @Test
    fun save_changingTheBaseUrl_keepsCredentialsTheUserRetyped() =
        runTest {
            profiles.upsert(gateway)
            credentials.put(CredentialRef("gw"), Secret("key-for-one"))
            credentials.put(gateway.secretHeaderRef("X-Org"), Secret("org-for-one"))

            useCase().save(
                gateway.copy(baseUrl = "https://gw-two.example/v1"),
                newSecret = Secret("key-for-two"),
                headerSecrets = mapOf("X-Org" to SecretEdit.Replace(Secret("org-for-two"))),
            )

            assertEquals("key-for-two", credentials.get(CredentialRef("gw"))?.reveal())
            assertEquals("org-for-two", credentials.get(gateway.secretHeaderRef("X-Org"))?.reveal())
        }

    @Test
    fun save_keepingTheBaseUrl_leavesCredentialsAlone() =
        runTest {
            profiles.upsert(gateway)
            credentials.put(CredentialRef("gw"), Secret("key-for-one"))

            useCase().save(gateway.copy(displayName = "Renamed gateway"))

            assertEquals("key-for-one", credentials.get(CredentialRef("gw"))?.reveal())
        }

    @Test
    fun listModels_ofASavedProfileWithANewAddress_doesNotSendTheStoredCredentialThere() =
        runTest {
            profiles.upsert(gateway.copy(secretHeaderNames = emptySet()))
            credentials.put(CredentialRef("gw"), Secret("key-for-one"))

            val outcome =
                useCase().listModels(
                    gateway.copy(secretHeaderNames = emptySet(), baseUrl = "https://elsewhere.example/v1"),
                    typedSecret = null,
                )

            assertTrue(outcome is ModelListOutcome.Invalid)
            verify(exactly = 0) { factory.create(any()) }
        }

    @Test
    fun listModels_ofASavedProfileWithANewAddress_usesTheSecretTheUserTyped() =
        runTest {
            profiles.upsert(gateway.copy(secretHeaderNames = emptySet()))
            credentials.put(CredentialRef("gw"), Secret("key-for-one"))
            val configuration = slot<ProviderConfiguration>()
            every { factory.create(capture(configuration)) } returns FakeLlmProvider()

            useCase().listModels(
                gateway.copy(secretHeaderNames = emptySet(), baseUrl = "https://elsewhere.example/v1"),
                typedSecret = Secret("typed-for-elsewhere"),
            )

            assertEquals("typed-for-elsewhere", configuration.captured.apiKey?.reveal())
        }

    @Test
    fun credentialState_forAnInvalidatedCredential_saysItMustBeEnteredAgain() =
        runTest {
            val invalidated =
                object : com.example.appfunctions.agent.llm.configuration.CredentialRepository by credentials {
                    override suspend fun isInvalidated(ref: CredentialRef): Boolean = ref == geminiRef
                }
            val case =
                ManageProviderProfilesUseCase(
                    profiles,
                    invalidated,
                    DefaultProviderResolver(profiles, invalidated, BuiltInGeminiKey(null), devPolicy),
                    factory,
                    BuiltInGeminiKey(null),
                    devPolicy,
                )

            assertEquals(CredentialState.INVALIDATED, case.credentialState(ProviderProfile.defaultGemini()))
            assertEquals(CredentialState.NONE, case.credentialState(local))
        }
}
