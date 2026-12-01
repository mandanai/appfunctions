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
import com.example.appfunctions.agent.domain.FULL_TEST_CAPABILITIES
import com.example.appfunctions.agent.domain.FakeLlmProvider
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.domain.providers.CredentialState
import com.example.appfunctions.agent.domain.providers.DiagnosticFinding
import com.example.appfunctions.agent.domain.providers.DiagnosticScope
import com.example.appfunctions.agent.domain.providers.DiagnosticStatus
import com.example.appfunctions.agent.domain.providers.DiagnosticStep
import com.example.appfunctions.agent.domain.providers.DiagnosticsReport
import com.example.appfunctions.agent.domain.providers.ManageProviderProfilesUseCase
import com.example.appfunctions.agent.domain.providers.RunConnectionDiagnosticsUseCase
import com.example.appfunctions.agent.domain.providers.SyntheticTestTool
import com.example.appfunctions.agent.domain.providers.TestOutcome
import com.example.appfunctions.agent.domain.providers.ValidateProviderProfileUseCase
import com.example.appfunctions.agent.domain.tools.AppFunctionSchemaMapper
import com.example.appfunctions.agent.domain.tools.BuildToolSetUseCase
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
import com.example.appfunctions.agent.llm.core.LlmProvider
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.llm.core.ModelInfo
import com.example.appfunctions.agent.llm.core.ModelProbeResult
import com.example.appfunctions.agent.security.TransportPolicy
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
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
    private lateinit var diagnostics: RunConnectionDiagnosticsUseCase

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
        diagnostics = RunConnectionDiagnosticsUseCase(manage, factory, SyntheticTestTool(BuildToolSetUseCase(AppFunctionSchemaMapper())))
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
        return ProviderEditorViewModel(SavedStateHandle(args), manage, validate, diagnostics)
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

            viewModel.edit {
                copy(
                    baseUrl = "http://example.com/v1",
                    temperature = "5",
                    headers = listOf(HeaderRow(1, "Authorization", "Bearer x")),
                )
            }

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

    private fun ProviderEditorViewModel.report(): DiagnosticsReport = (uiState.value.connectionTest as ConnectionTestUiState.Done).report

    @Test
    fun aCheck_showsEachStepAndNeverAsksAModel() =
        runTest {
            val provider = FakeLlmProvider().apply { modelsResult = ModelDiscoveryResult.Success(listOf(ModelInfo("llama3"))) }
            every { factory.create(any()) } returns provider
            val viewModel = editor("local")

            viewModel.runDiagnostics(DiagnosticScope.CHECK)

            val report = viewModel.report()
            assertEquals(DiagnosticStatus.PASSED, report.step(DiagnosticStep.MODEL).status)
            assertEquals(DiagnosticStatus.NOT_RUN, report.step(DiagnosticStep.COMPLETION).status)
            assertTrue(provider.requests.isEmpty())
        }

    @Test
    fun aFailingServer_isShownAsAFailedStepWithItsError() =
        runTest {
            val error = LlmError.Authentication("bad key")
            every { factory.create(any()) } returns FakeLlmProvider().apply { modelsResult = ModelDiscoveryResult.Failure(error) }
            val viewModel = editor("local")

            viewModel.runDiagnostics(DiagnosticScope.FULL)

            val auth = viewModel.report().step(DiagnosticStep.AUTHENTICATION)
            assertEquals(DiagnosticStatus.FAILED, auth.status)
            assertEquals(DiagnosticFinding.Failed(error), auth.finding)
        }

    @Test
    fun diagnostics_ofAFormThatDoesNotParse_makeNoRequest() =
        runTest {
            val viewModel = editor("local")
            viewModel.edit { copy(topP = "high") }

            viewModel.runDiagnostics(DiagnosticScope.FULL)

            assertEquals(ConnectionTestUiState.Invalid, viewModel.uiState.value.connectionTest)
            verify(exactly = 0) { factory.create(any()) }
        }

    @Test
    fun diagnostics_ofADraftWithProblems_areReportedAsInvalid() =
        runTest {
            val viewModel = editor("local")
            viewModel.edit { copy(baseUrl = "http://example.com/v1") }

            viewModel.runDiagnostics(DiagnosticScope.CHECK)

            assertEquals(ConnectionTestUiState.Invalid, viewModel.uiState.value.connectionTest)
        }

    @Test
    fun nothingIsTestedUntilThePersonAsks_andEditingDiscardsAnOutdatedResult() =
        runTest {
            val provider = FakeLlmProvider().apply { modelsResult = ModelDiscoveryResult.Success(listOf(ModelInfo("llama3"))) }
            every { factory.create(any()) } returns provider
            val viewModel = editor("local")
            viewModel.edit { copy(displayName = "Edited", temperature = "0.2") }
            assertEquals(ConnectionTestUiState.Idle, viewModel.uiState.value.connectionTest)
            assertEquals(0, provider.listModelsCalls)
            assertTrue(provider.requests.isEmpty())

            viewModel.runDiagnostics(DiagnosticScope.CHECK)
            assertTrue(viewModel.uiState.value.connectionTest is ConnectionTestUiState.Done)

            viewModel.edit { copy(modelId = "other-model") }

            assertEquals(ConnectionTestUiState.Idle, viewModel.uiState.value.connectionTest)
        }

    @Test
    fun editingWhileATestIsRunning_neverShowsItsLateResultForTheEditedForm() =
        runTest {
            val viewModel = editor("local")
            val gate = CompletableDeferred<Unit>()
            val provider = mockk<LlmProvider>()
            every { provider.capabilitiesFor(any()) } returns FULL_TEST_CAPABILITIES
            coEvery { provider.probeModels() } coAnswers {
                gate.await()
                ModelProbeResult.Listed(listOf("llama3"))
            }
            every { factory.create(any()) } returns provider
            viewModel.runDiagnostics(DiagnosticScope.CHECK)
            assertEquals(ConnectionTestUiState.Running(DiagnosticScope.CHECK), viewModel.uiState.value.connectionTest)

            viewModel.edit { copy(modelId = "edited") }
            gate.complete(Unit)

            assertEquals(ConnectionTestUiState.Idle, viewModel.uiState.value.connectionTest)
        }

    @Test
    fun aFinishedTest_isRememberedForTheProviderList() =
        runTest {
            every {
                factory.create(
                    any(),
                )
            } returns FakeLlmProvider().apply { modelsResult = ModelDiscoveryResult.Success(listOf(ModelInfo("llama3"))) }
            val viewModel = editor("local")

            viewModel.runDiagnostics(DiagnosticScope.CHECK)

            assertEquals(TestOutcome.PASSED, manage.observeItems().first().single { it.profile.id == "local" }.lastTest?.outcome)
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
    fun revealingASecret_isOnlyHeldInMemoryAndHiddenAgainOnRequestAndAfterSave() =
        runTest {
            val viewModel = editor("local")
            viewModel.onCredentialInput("sk-typed")

            viewModel.onToggleRevealApiKey()
            viewModel.onToggleRevealHeader(7)
            assertTrue(viewModel.uiState.value.revealApiKey)
            assertEquals(setOf(7L), viewModel.uiState.value.revealedHeaders)

            viewModel.onHideSecrets()
            assertFalse(viewModel.uiState.value.revealApiKey)
            assertEquals(emptySet<Long>(), viewModel.uiState.value.revealedHeaders)

            viewModel.onToggleRevealApiKey()
            viewModel.save()
            assertFalse(viewModel.uiState.value.revealApiKey)
        }

    @Test
    fun removingAHeaderRow_dropsItsRevealState() =
        runTest {
            val viewModel = editor("local")
            viewModel.edit { copy(headers = listOf(HeaderRow(1, "X-Token", "v", secret = true))) }
            viewModel.onToggleRevealHeader(1)

            viewModel.edit { copy(headers = emptyList()) }

            assertEquals(emptySet<Long>(), viewModel.uiState.value.revealedHeaders)
        }

    @Test
    fun aTypedHeaderSecret_isStoredEncryptedAndNeverKeptInTheProfileOrPrintedState() =
        runTest {
            val viewModel = editor("local")
            viewModel.edit { copy(headers = listOf(HeaderRow(1, "X-Api-Key", "header-secret-value", secret = true))) }

            viewModel.save()

            val saved = profiles.get("local")!!
            assertEquals(setOf("X-Api-Key"), saved.secretHeaderNames)
            assertEquals("header-secret-value", credentials.get(saved.secretHeaderRef("X-Api-Key"))?.reveal())
            assertFalse(saved.toString().contains("header-secret-value"))
            assertFalse(viewModel.uiState.value.toString().contains("header-secret-value"))
        }

    @Test
    fun aSecretHeaderWithoutAValue_blocksSaving() =
        runTest {
            val viewModel = editor("local")

            viewModel.edit { copy(headers = listOf(HeaderRow(1, "X-Token", secret = true))) }

            assertTrue(ProfileProblem.MissingSecretHeader("X-Token") in viewModel.uiState.value.problems)
            assertFalse(viewModel.uiState.value.canSave)
        }

    @Test
    fun aStoredSecretHeader_isLoadedAsPresentAndKeptWhenNothingIsTyped() =
        runTest {
            val withHeader = local.copy(secretHeaderNames = setOf("X-Token"))
            profiles.upsert(withHeader)
            credentials.put(withHeader.secretHeaderRef("X-Token"), Secret("stored-value"))
            val viewModel = editor("local")
            val row = viewModel.uiState.value.form.headers.single()
            assertEquals("X-Token", row.storedAs)
            assertEquals("", row.value)
            assertTrue(viewModel.uiState.value.canSave)

            viewModel.edit { copy(displayName = "Renamed") }
            viewModel.save()

            assertEquals("stored-value", credentials.get(withHeader.secretHeaderRef("X-Token"))?.reveal())
        }

    @Test
    fun diagnostics_sendTheTypedHeaderSecretWithoutSavingIt() =
        runTest {
            val viewModel = editor("local")
            viewModel.edit { copy(headers = listOf(HeaderRow(1, "X-Token", "typed-header", secret = true))) }
            val configuration = slot<ProviderConfiguration>()
            every { factory.create(capture(configuration)) } returns FakeLlmProvider()

            viewModel.runDiagnostics(DiagnosticScope.CHECK)

            val openAi = configuration.captured as ProviderConfiguration.OpenAiCompatible
            assertEquals("typed-header", openAi.secretHeaders.getValue("X-Token").reveal())
            assertNull(credentials.get(local.secretHeaderRef("X-Token")))
        }

    @Test
    fun models_areOnlyLoadedWhenAskedFor() =
        runTest {
            val provider = FakeLlmProvider().apply { modelsResult = ModelDiscoveryResult.Success(listOf(ModelInfo("a"), ModelInfo("b"))) }
            every { factory.create(any()) } returns provider
            val viewModel = editor("local")

            viewModel.edit { copy(displayName = "Edited", baseUrl = "http://localhost:1234/v1") }
            assertEquals(0, provider.listModelsCalls)
            assertEquals(ModelListUiState.Idle, viewModel.uiState.value.modelList)

            viewModel.loadModels()
            assertEquals(1, provider.listModelsCalls)
            assertEquals(ModelListUiState.Loaded(listOf("a", "b")), viewModel.uiState.value.modelList)
        }

    @Test
    fun aLoadedModelList_survivesPickingAModelButNotChangingTheServer() =
        runTest {
            every { factory.create(any()) } returns
                FakeLlmProvider().apply { modelsResult = ModelDiscoveryResult.Success(listOf(ModelInfo("a"))) }
            val viewModel = editor("local")
            viewModel.loadModels()

            viewModel.edit { copy(modelId = "a") }
            assertEquals(ModelListUiState.Loaded(listOf("a")), viewModel.uiState.value.modelList)

            viewModel.edit { copy(baseUrl = "http://localhost:9999/v1") }
            assertEquals(ModelListUiState.Idle, viewModel.uiState.value.modelList)
        }

    @Test
    fun aLoadedModelList_isDroppedWhenTheKeyChanges() =
        runTest {
            every { factory.create(any()) } returns
                FakeLlmProvider().apply { modelsResult = ModelDiscoveryResult.Success(listOf(ModelInfo("a"))) }
            val viewModel = editor("local")
            viewModel.loadModels()

            viewModel.onCredentialInput("sk-other")

            assertEquals(ModelListUiState.Idle, viewModel.uiState.value.modelList)
        }

    @Test
    fun modelListing_reportsUnsupportedFailureAndAnUnparsableForm() =
        runTest {
            val provider = FakeLlmProvider()
            every { factory.create(any()) } returns provider
            val viewModel = editor("local")

            provider.modelsResult = ModelDiscoveryResult.Unsupported("no listing")
            viewModel.loadModels()
            assertEquals(ModelListUiState.Unsupported, viewModel.uiState.value.modelList)

            provider.modelsResult = ModelDiscoveryResult.Failure(LlmError.Authentication("bad key"))
            viewModel.loadModels()
            assertEquals(ModelListUiState.Failed(LlmError.Authentication("bad key")), viewModel.uiState.value.modelList)

            viewModel.edit { copy(topP = "high") }
            viewModel.loadModels()
            assertEquals(ModelListUiState.Invalid, viewModel.uiState.value.modelList)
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
