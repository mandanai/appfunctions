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
package com.example.appfunctions.agent.ui.screens.providers

import androidx.lifecycle.SavedStateHandle
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.domain.FakeLlmProvider
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.domain.providers.CredentialState
import com.example.appfunctions.agent.domain.providers.ManageProviderProfilesUseCase
import com.example.appfunctions.agent.domain.providers.ValidateProviderProfileUseCase
import com.example.appfunctions.agent.llm.configuration.AuthHeader
import com.example.appfunctions.agent.llm.configuration.BuiltInGeminiKey
import com.example.appfunctions.agent.llm.configuration.CredentialRef
import com.example.appfunctions.agent.llm.configuration.DefaultProviderResolver
import com.example.appfunctions.agent.llm.configuration.FakeCredentialRepository
import com.example.appfunctions.agent.llm.configuration.FakeProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.ProfileProblem
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.Secret
import com.example.appfunctions.agent.llm.core.ConnectionTestResult
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.security.TransportPolicy
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProviderEditorViewModelTest {
    private lateinit var profiles: FakeProviderProfileRepository
    private lateinit var credentials: FakeCredentialRepository
    private lateinit var factory: LlmProviderFactory
    private lateinit var manage: ManageProviderProfilesUseCase
    private lateinit var validate: ValidateProviderProfileUseCase

    private val local =
        ProviderProfile(
            id = "local",
            displayName = "Local",
            providerType = LlmProviderName.OPENAI_COMPATIBLE,
            baseUrl = "http://localhost:11434/v1",
            modelId = "llama3",
            authHeader = AuthHeader.None,
            allowCleartextHttp = true,
        )
    private val other = local.copy(id = "other", displayName = "Other")

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        profiles = FakeProviderProfileRepository(listOf(local, other))
        credentials = FakeCredentialRepository()
        factory = mockk()
        val builtIn = BuiltInGeminiKey(null)
        val devPolicy = TransportPolicy(cleartextAvailable = true)
        val resolver = DefaultProviderResolver(profiles, credentials, builtIn, devPolicy)
        manage = ManageProviderProfilesUseCase(profiles, credentials, resolver, factory, builtIn, devPolicy)
        validate = ValidateProviderProfileUseCase(profiles, resolver, devPolicy)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun editor(
        profileId: String? = null,
        type: LlmProviderName? = null,
    ): ProviderEditorViewModel {
        val args =
            buildMap<String, Any?> {
                profileId?.let { put(ProviderEditorViewModel.ARG_PROFILE_ID, it) }
                type?.let { put(ProviderEditorViewModel.ARG_NEW_TYPE, it.name) }
            }
        return ProviderEditorViewModel(SavedStateHandle(args), manage, validate)
    }

    private fun ProviderEditorViewModel.edit(transform: ProviderForm.() -> ProviderForm) = onFormChange(uiState.value.form.transform())

    @Test
    fun anExistingProfile_isLoadedIntoTheForm() =
        runTest {
            val state = editor("local").uiState.value

            assertEquals(EditorPhase.READY, state.phase)
            assertFalse(state.isNew)
            assertEquals("Local", state.form.displayName)
            assertEquals("llama3", state.form.modelId)
            assertEquals(CredentialState.NONE, state.credential.state)
            assertTrue(state.canSave)
        }

    @Test
    fun anUnknownProfile_isReportedAsMissing() =
        runTest {
            assertEquals(EditorPhase.NOT_FOUND, editor("gone").uiState.value.phase)
        }

    @Test
    fun aNewOpenAiProfile_needsAKeyBecauseItsDefaultServerIsOpenAi() =
        runTest {
            val viewModel = editor(type = LlmProviderName.OPENAI_COMPATIBLE)

            val initial = viewModel.uiState.value
            assertTrue(initial.isNew)
            assertEquals(ProviderProfile.OPENAI_BASE_URL, initial.form.baseUrl)
            assertEquals(listOf(ProfileProblem.MissingCredential), initial.problems)
            assertFalse(initial.canSave)

            viewModel.onCredentialInput("sk-typed")

            assertTrue(viewModel.uiState.value.canSave)
        }

    @Test
    fun aNewProfileIsNotPersistedUntilSaved() =
        runTest {
            editor(type = LlmProviderName.GEMINI)

            assertEquals(listOf(ProviderProfile.DEFAULT_GEMINI_ID, "local", "other"), profiles.profiles.first().map { it.id })
        }

    @Test
    fun editing_revalidatesAndTheInvalidFormCannotBeSaved() =
        runTest {
            val viewModel = editor("local")

            viewModel.edit { copy(displayName = "  ") }
            assertEquals(listOf(ProfileProblem.BlankName), viewModel.uiState.value.problems)
            assertFalse(viewModel.uiState.value.canSave)

            viewModel.edit { copy(displayName = "other") }
            assertEquals(listOf(ProfileProblem.DuplicateName), viewModel.uiState.value.problems)

            viewModel.save()

            assertNull(viewModel.uiState.value.exit)
            assertEquals("Local", profiles.get("local")?.displayName)
        }

    @Test
    fun textThatDoesNotParse_blocksSavingAndNamesTheField() =
        runTest {
            val viewModel = editor("local")

            viewModel.edit { copy(temperature = "warm", extraBody = "[1]") }

            val state = viewModel.uiState.value
            assertEquals(setOf(FormField.TEMPERATURE, FormField.EXTRA_BODY), state.formErrors)
            assertFalse(state.canSave)
        }

    @Test
    fun valueProblemsComeFromTheValidator() =
        runTest {
            val viewModel = editor("local")

            viewModel.edit { copy(baseUrl = "http://example.com/v1", temperature = "5", customHeaders = "Authorization: Bearer x") }

            val problems = viewModel.uiState.value.problems
            assertTrue(problems.any { it is ProfileProblem.BaseUrl })
            assertTrue(ProfileProblem.TemperatureOutOfRange in problems)
            assertTrue(problems.any { it is ProfileProblem.ReservedHeaderName })
        }

    @Test
    fun save_persistsTheEditedProfileAndClosesTheEditor() =
        runTest {
            val viewModel = editor("local")
            viewModel.edit { copy(displayName = "Renamed", temperature = "0.5", streaming = true) }

            viewModel.save()

            val saved = profiles.get("local")!!
            assertEquals("Renamed", saved.displayName)
            assertEquals(0.5, saved.temperature)
            assertTrue(saved.streaming)
            assertEquals(EditorExit.Back, viewModel.uiState.value.exit)
        }

    @Test
    fun save_storesATypedCredentialAndNeverKeepsItInTheProfile() =
        runTest {
            val viewModel = editor("local")
            viewModel.onCredentialInput("  sk-typed ")

            viewModel.save()

            assertEquals("sk-typed", credentials.get(CredentialRef("local"))?.reveal())
            assertEquals(CredentialRef("local"), profiles.get("local")?.credentialRef)
            assertFalse(profiles.get("local").toString().contains("sk-typed"))
        }

    @Test
    fun aStoredCredential_isOnlyReportedAsPresent_andReplacingOrClearingIsDeferredToSave() =
        runTest {
            credentials.put(CredentialRef("local"), Secret("sk-old"))
            val viewModel = editor("local")
            assertEquals(CredentialState.STORED, viewModel.uiState.value.credential.state)
            assertEquals("", viewModel.uiState.value.credential.input)

            viewModel.onClearCredential()
            assertTrue(viewModel.uiState.value.credential.clearOnSave)
            assertEquals("sk-old", credentials.get(CredentialRef("local"))?.reveal())

            viewModel.onKeepCredential()
            assertFalse(viewModel.uiState.value.credential.clearOnSave)

            viewModel.onClearCredential()
            viewModel.save()

            assertNull(credentials.get(CredentialRef("local")))
        }

    @Test
    fun clearingGeminisOnlyCredential_makesTheFormInvalid() =
        runTest {
            credentials.put(CredentialRef(ProviderProfile.DEFAULT_GEMINI_ID), Secret("key"))
            val viewModel = editor(ProviderProfile.DEFAULT_GEMINI_ID)
            assertTrue(viewModel.uiState.value.canSave)

            viewModel.onClearCredential()

            assertEquals(listOf(ProfileProblem.MissingCredential), viewModel.uiState.value.problems)
            assertFalse(viewModel.uiState.value.canSave)
        }

    @Test
    fun testConnection_reportsSuccessAndFailure() =
        runTest {
            val viewModel = editor("local")
            every { factory.create(any()) } returns FakeLlmProvider().apply { connectionResult = ConnectionTestResult.Success(17) }
            viewModel.testConnection()
            assertEquals(ConnectionTestUiState.Success(17), viewModel.uiState.value.connectionTest)

            every { factory.create(any()) } returns
                FakeLlmProvider().apply { connectionResult = ConnectionTestResult.Failure(LlmError.Authentication("bad key")) }
            viewModel.testConnection()
            assertEquals(ConnectionTestUiState.Failure("bad key"), viewModel.uiState.value.connectionTest)
        }

    @Test
    fun testConnection_ofAFormThatDoesNotParse_makesNoRequest() =
        runTest {
            val viewModel = editor("local")
            viewModel.edit { copy(topP = "high") }

            viewModel.testConnection()

            assertEquals(ConnectionTestUiState.Invalid, viewModel.uiState.value.connectionTest)
        }

    @Test
    fun changingTheForm_discardsAnOutdatedTestResult() =
        runTest {
            val viewModel = editor("local")
            every { factory.create(any()) } returns FakeLlmProvider().apply { connectionResult = ConnectionTestResult.Success(1) }
            viewModel.testConnection()

            viewModel.edit { copy(modelId = "other-model") }

            assertEquals(ConnectionTestUiState.Idle, viewModel.uiState.value.connectionTest)
        }

    @Test
    fun editingWhileATestIsRunning_neverShowsItsLateResultForTheEditedForm() =
        runTest {
            val viewModel = editor("local")
            val gate = CompletableDeferred<Unit>()
            val provider = mockk<LlmProvider>()
            coEvery { provider.testConnection() } coAnswers {
                gate.await()
                ConnectionTestResult.Success(5)
            }
            every { factory.create(any()) } returns provider
            viewModel.testConnection()
            assertEquals(ConnectionTestUiState.Testing, viewModel.uiState.value.connectionTest)

            viewModel.edit { copy(modelId = "edited") }
            gate.complete(Unit)

            assertEquals(ConnectionTestUiState.Idle, viewModel.uiState.value.connectionTest)
        }

    @Test
    fun theTypedKeyNeverAppearsWhenTheStateIsPrinted() =
        runTest {
            val viewModel = editor("local")

            viewModel.onCredentialInput("sk-very-secret")

            assertEquals("sk-very-secret", viewModel.uiState.value.credential.input)
            assertFalse(viewModel.uiState.value.toString().contains("sk-very-secret"))
            assertFalse(viewModel.uiState.value.credential.toString().contains("sk-very-secret"))
        }

    @Test
    fun duplicate_opensTheCopyWithoutItsCredential() =
        runTest {
            credentials.put(CredentialRef("local"), Secret("sk"))
            val viewModel = editor("local")

            viewModel.duplicate()

            assertEquals(EditorExit.OpenProfile("copy-of-local"), viewModel.uiState.value.exit)
            assertNull(credentials.get(CredentialRef("copy-of-local")))
        }

    @Test
    fun delete_removesTheProfileAndClosesTheEditor() =
        runTest {
            val viewModel = editor("local")

            viewModel.delete()

            assertNull(profiles.get("local"))
            assertEquals(EditorExit.Back, viewModel.uiState.value.exit)
        }

    @Test
    fun theBuiltInProfileCannotBeDeletedAndANewOneHasNothingToDeleteOrDuplicate() =
        runTest {
            val builtIn = editor(ProviderProfile.DEFAULT_GEMINI_ID)
            assertTrue(builtIn.uiState.value.isBuiltIn)
            builtIn.delete()
            assertNull(builtIn.uiState.value.exit)

            val fresh = editor(type = LlmProviderName.OPENAI_COMPATIBLE)
            fresh.delete()
            fresh.duplicate()
            assertNull(fresh.uiState.value.exit)
        }

    @Test
    fun onExitHandled_clearsTheExit() =
        runTest {
            val viewModel = editor("local")
            viewModel.save()

            viewModel.onExitHandled()

            assertNull(viewModel.uiState.value.exit)
        }
}
