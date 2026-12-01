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
import com.example.appfunctions.agent.domain.FULL_TEST_CAPABILITIES
import com.example.appfunctions.agent.domain.FakeLlmProvider
import com.example.appfunctions.agent.domain.LlmProviderFactory
import com.example.appfunctions.agent.domain.tools.AppFunctionSchemaMapper
import com.example.appfunctions.agent.domain.tools.BuildToolSetUseCase
import com.example.appfunctions.agent.domain.tools.ToolNamingPolicy
import com.example.appfunctions.agent.llm.configuration.AuthHeader
import com.example.appfunctions.agent.llm.configuration.BuiltInGeminiKey
import com.example.appfunctions.agent.llm.configuration.DefaultProviderResolver
import com.example.appfunctions.agent.llm.configuration.FakeCredentialRepository
import com.example.appfunctions.agent.llm.configuration.FakeProviderProfileRepository
import com.example.appfunctions.agent.llm.configuration.ProfileProblem
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ToolCallingMode
import com.example.appfunctions.agent.llm.core.AssistantPart
import com.example.appfunctions.agent.llm.core.ConversationItem
import com.example.appfunctions.agent.llm.core.DroppedParameter
import com.example.appfunctions.agent.llm.core.FinishReason
import com.example.appfunctions.agent.llm.core.GenerationParameter
import com.example.appfunctions.agent.llm.core.LlmError
import com.example.appfunctions.agent.llm.core.LlmResponse
import com.example.appfunctions.agent.llm.core.ModelDiscoveryResult
import com.example.appfunctions.agent.llm.core.ModelInfo
import com.example.appfunctions.agent.llm.core.NetworkFailureKind
import com.example.appfunctions.agent.llm.core.Support
import com.example.appfunctions.agent.llm.core.TokenUsage
import com.example.appfunctions.agent.security.TransportPolicy
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunConnectionDiagnosticsUseCaseTest {
    private val profiles = FakeProviderProfileRepository()
    private val credentials = FakeCredentialRepository()
    private val factory: LlmProviderFactory = mockk()
    private val provider = FakeLlmProvider()
    private val syntheticTool = SyntheticTestTool(BuildToolSetUseCase(AppFunctionSchemaMapper()))
    private val devPolicy = TransportPolicy(cleartextAvailable = true)

    private val draft =
        ProviderProfile(
            id = "local",
            displayName = "Local",
            providerType = LlmProviderName.OPENAI_COMPATIBLE,
            baseUrl = "http://localhost:11434/v1/",
            modelId = "m",
            authHeader = AuthHeader.None,
            allowCleartextHttp = true,
        )

    private val alias = syntheticTool.toolSet(ToolNamingPolicy.GEMINI).registry.aliasFor(SyntheticTestTool.REF)!!

    private fun useCase(): RunConnectionDiagnosticsUseCase {
        val resolver = DefaultProviderResolver(profiles, credentials, BuiltInGeminiKey(null), devPolicy)
        val manage = ManageProviderProfilesUseCase(profiles, credentials, resolver, factory, BuiltInGeminiKey(null), devPolicy)
        every { factory.create(any()) } returns provider
        return RunConnectionDiagnosticsUseCase(manage, factory, syntheticTool)
    }

    private suspend fun run(
        scope: DiagnosticScope,
        profile: ProviderProfile = draft,
    ): DiagnosticsReport =
        (useCase()(profile, typedSecret = null, headerSecrets = emptyMap(), scope = scope) as DiagnosticsOutcome.Completed).report

    private fun listed(vararg ids: String) {
        provider.modelsResult = ModelDiscoveryResult.Success(ids.map(::ModelInfo))
    }

    private fun text(
        text: String,
        usage: TokenUsage? = null,
        warnings: List<DroppedParameter> = emptyList(),
        finishReason: FinishReason = FinishReason.STOP,
    ) = LlmResponse.Success(ConversationItem.AssistantTurn(listOf(AssistantPart.Text(text))), finishReason, usage, warnings)

    private fun call(
        name: String = alias,
        arguments: String = """{"value":"ping"}""",
    ) = LlmResponse.Success(
        ConversationItem.AssistantTurn(listOf(AssistantPart.ToolCall("c1", name, arguments))),
        FinishReason.TOOL_CALLS,
    )

    private fun DiagnosticsReport.status(step: DiagnosticStep) = step(step).status

    @Test
    fun everyStepPasses_andEachCarriesItsOwnLatencyAndFacts() =
        runTest {
            listed("m", "other")
            provider.enqueueResponse(text("OK", usage = TokenUsage(5, 1, 6)))
            provider.enqueueResponse(call())

            val report = run(DiagnosticScope.FULL)

            assertEquals(DiagnosticStep.entries.toList(), report.steps.map { it.step })
            assertTrue(report.steps.all { it.status == DiagnosticStatus.PASSED })
            assertEquals(2, report.observed.listedModelCount)
            assertEquals(TokenUsage(5, 1, 6), report.observed.usage)
            assertEquals(true, report.observed.toolCallSeen)
            assertEquals("m", report.model)
            assertEquals(FULL_TEST_CAPABILITIES, report.expectedCapabilities)
        }

    @Test
    fun aCheck_neverAsksAModelForAnything() =
        runTest {
            listed("m")

            val report = run(DiagnosticScope.CHECK)

            assertTrue(provider.requests.isEmpty())
            assertEquals(DiagnosticStatus.PASSED, report.status(DiagnosticStep.MODEL))
            assertEquals(DiagnosticStatus.NOT_RUN, report.status(DiagnosticStep.COMPLETION))
            assertEquals(DiagnosticStatus.NOT_RUN, report.status(DiagnosticStep.TOOL_CALLING))
        }

    @Test
    fun anUnreachableServer_failsReachabilityAndSkipsTheRest() =
        runTest {
            val error = LlmError.Network("no route", kind = NetworkFailureKind.DNS)
            provider.modelsResult = ModelDiscoveryResult.Failure(error)

            val report = run(DiagnosticScope.FULL)

            assertEquals(DiagnosticStatus.FAILED, report.status(DiagnosticStep.REACHABILITY))
            assertEquals(DiagnosticFinding.Failed(error), report.step(DiagnosticStep.REACHABILITY).finding)
            DiagnosticStep.entries.drop(1).forEach { assertEquals(it.name, DiagnosticStatus.SKIPPED, report.status(it)) }
            assertTrue(provider.requests.isEmpty())
        }

    @Test
    fun aRejectedKey_passesReachabilityButFailsAuthentication() =
        runTest {
            provider.modelsResult = ModelDiscoveryResult.Failure(LlmError.Authentication("bad key"))

            val report = run(DiagnosticScope.FULL)

            assertEquals(DiagnosticStatus.PASSED, report.status(DiagnosticStep.REACHABILITY))
            assertEquals(DiagnosticStatus.FAILED, report.status(DiagnosticStep.AUTHENTICATION))
            assertEquals(DiagnosticStatus.SKIPPED, report.status(DiagnosticStep.MODEL))
            assertTrue(provider.requests.isEmpty())
        }

    @Test
    fun aServerWithoutAModelList_leavesAuthenticationAndModelOpenInACheck() =
        runTest {
            provider.modelsResult = ModelDiscoveryResult.Unsupported("no list")

            val report = run(DiagnosticScope.CHECK)

            assertEquals(DiagnosticStatus.PASSED, report.status(DiagnosticStep.REACHABILITY))
            assertEquals(DiagnosticStatus.WARNING, report.status(DiagnosticStep.AUTHENTICATION))
            assertEquals(DiagnosticFinding.ListingUnavailable, report.step(DiagnosticStep.AUTHENTICATION).finding)
            assertEquals(DiagnosticStatus.WARNING, report.status(DiagnosticStep.MODEL))
        }

    @Test
    fun aServerWithoutAModelList_isSettledByTheCompletion() =
        runTest {
            provider.modelsResult = ModelDiscoveryResult.Unsupported("no list")
            provider.enqueueResponse(text("OK"))
            provider.enqueueResponse(call())

            val report = run(DiagnosticScope.FULL)

            assertEquals(DiagnosticStatus.PASSED, report.status(DiagnosticStep.AUTHENTICATION))
            assertEquals(DiagnosticStatus.PASSED, report.status(DiagnosticStep.MODEL))
            assertEquals(DiagnosticFinding.AcceptedByCompletion, report.step(DiagnosticStep.MODEL).finding)
        }

    @Test
    fun withoutAModelList_aRejectedCompletionSettlesAuthenticationAndTheModelAsFailed() =
        runTest {
            provider.modelsResult = ModelDiscoveryResult.Unsupported("no list")
            provider.enqueueResponse(LlmResponse.Failure(LlmError.Authentication("bad key")))

            val auth = run(DiagnosticScope.FULL)
            assertEquals(DiagnosticStatus.FAILED, auth.status(DiagnosticStep.AUTHENTICATION))
            assertEquals(DiagnosticStatus.FAILED, auth.status(DiagnosticStep.COMPLETION))
            assertEquals(DiagnosticStatus.SKIPPED, auth.status(DiagnosticStep.TOOL_CALLING))

            provider.enqueueResponse(LlmResponse.Failure(LlmError.InvalidRequest("unknown model")))
            val model = run(DiagnosticScope.FULL)
            assertEquals(DiagnosticStatus.FAILED, model.status(DiagnosticStep.MODEL))
        }

    @Test
    fun aModelTheServerDoesNotList_isAWarningAndTheTestGoesOn() =
        runTest {
            listed("something-else")
            provider.enqueueResponse(text("OK"))
            provider.enqueueResponse(call())

            val report = run(DiagnosticScope.FULL)

            assertEquals(DiagnosticStatus.WARNING, report.status(DiagnosticStep.MODEL))
            assertEquals(DiagnosticFinding.ModelNotListed("m"), report.step(DiagnosticStep.MODEL).finding)
            assertEquals(DiagnosticStatus.PASSED, report.status(DiagnosticStep.COMPLETION))
        }

    @Test
    fun aGeminiStyleModelsPrefix_doesNotCountAsMissing() =
        runTest {
            listed("models/m")

            assertEquals(DiagnosticStatus.PASSED, run(DiagnosticScope.CHECK).status(DiagnosticStep.MODEL))
        }

    @Test
    fun withoutAChosenModel_theModelStepFailsAndNothingIsSent() =
        runTest {
            listed("a")

            val report = run(DiagnosticScope.FULL, draft.copy(modelId = " "))

            assertEquals(DiagnosticStatus.FAILED, report.status(DiagnosticStep.MODEL))
            assertEquals(DiagnosticFinding.NoModelChosen, report.step(DiagnosticStep.MODEL).finding)
            assertEquals(DiagnosticStatus.SKIPPED, report.status(DiagnosticStep.COMPLETION))
            assertNull(report.expectedCapabilities)
            assertTrue(provider.requests.isEmpty())
        }

    @Test
    fun aReplyCutOffBeforeAnyText_stillCountsAsTheModelAcceptingTheRequest() =
        runTest {
            listed("m")
            provider.enqueueResponse(text("", finishReason = FinishReason.LENGTH))
            provider.enqueueResponse(call())

            val report = run(DiagnosticScope.FULL)

            assertEquals(DiagnosticStatus.PASSED, report.status(DiagnosticStep.COMPLETION))
            assertEquals(DiagnosticFinding.NoTextInReply, report.step(DiagnosticStep.COMPLETION).finding)
        }

    @Test
    fun settingsTheServerIgnores_areReportedAsAWarning() =
        runTest {
            listed("m")
            val dropped = listOf(DroppedParameter(GenerationParameter.TEMPERATURE, "not supported"))
            provider.enqueueResponse(text("OK", warnings = dropped))
            provider.enqueueResponse(call())

            val report = run(DiagnosticScope.FULL)

            assertEquals(DiagnosticStatus.WARNING, report.status(DiagnosticStep.COMPLETION))
            assertEquals(listOf(GenerationParameter.TEMPERATURE), report.observed.ignoredParameters)
        }

    @Test
    fun aFailedCompletion_isReportedWithItsErrorAndSkipsToolCalling() =
        runTest {
            listed("m")
            val error = LlmError.RateLimited("slow down", quotaExhausted = true)
            provider.enqueueResponse(LlmResponse.Failure(error))

            val report = run(DiagnosticScope.FULL)

            assertEquals(DiagnosticStatus.FAILED, report.status(DiagnosticStep.COMPLETION))
            assertEquals(DiagnosticFinding.Failed(error), report.step(DiagnosticStep.COMPLETION).finding)
            assertEquals(DiagnosticStatus.SKIPPED, report.status(DiagnosticStep.TOOL_CALLING))
            assertEquals(1, provider.requests.size)
        }

    @Test
    fun theCompletionUsesTheProfilesSettingsWithASmallLimit_andTheToolProbeSetsNoLimit() =
        runTest {
            listed("m")
            provider.enqueueResponse(text("OK"))
            provider.enqueueResponse(call())

            run(DiagnosticScope.FULL, draft.copy(temperature = 0.4, topP = 0.9, maxOutputTokens = 5000))

            val (completion, tool) = provider.requests
            assertEquals(64, completion.options.maxOutputTokens)
            assertEquals(0.4, completion.options.temperature)
            assertEquals(0.9, completion.options.topP)
            assertNull(tool.options.maxOutputTokens)
            assertTrue(completion.toolSet.isEmpty)
        }

    @Test
    fun theToolProbeOffersOnlyTheSyntheticToolAndNeverAnythingElse() =
        runTest {
            listed("m")
            provider.enqueueResponse(text("OK"))
            provider.enqueueResponse(call())

            run(DiagnosticScope.FULL)

            val declared = provider.requests.last().toolSet.registry.declarations
            assertEquals(listOf(SyntheticTestTool.REF), declared.map { it.ref })
            assertEquals(SyntheticTestTool.PACKAGE, declared.single().ref.packageName)
        }

    @Test
    fun aModelThatAnswersInTextInsteadOfCallingTheTool_isAWarning() =
        runTest {
            listed("m")
            provider.enqueueResponse(text("OK"))
            provider.enqueueResponse(text("I would call it but I won't"))

            val report = run(DiagnosticScope.FULL)

            assertEquals(DiagnosticStatus.WARNING, report.status(DiagnosticStep.TOOL_CALLING))
            assertEquals(DiagnosticFinding.ToolNotCalled, report.step(DiagnosticStep.TOOL_CALLING).finding)
            assertEquals(false, report.observed.toolCallSeen)
        }

    @Test
    fun aCallToTheWrongToolOrWithBrokenArguments_failsToolCalling() =
        runTest {
            listed("m")
            provider.enqueueResponse(text("OK"))
            provider.enqueueResponse(call(name = "some_real_function"))
            val wrongName = run(DiagnosticScope.FULL)
            assertEquals(DiagnosticStatus.FAILED, wrongName.status(DiagnosticStep.TOOL_CALLING))
            assertEquals(DiagnosticFinding.ToolCallMalformed("some_real_function"), wrongName.step(DiagnosticStep.TOOL_CALLING).finding)

            provider.enqueueResponse(text("OK"))
            provider.enqueueResponse(call(arguments = "not json"))
            val badArguments = run(DiagnosticScope.FULL)
            assertEquals(DiagnosticStatus.FAILED, badArguments.status(DiagnosticStep.TOOL_CALLING))
        }

    @Test
    fun aServerThatRejectsTools_failsToolCallingWithItsError() =
        runTest {
            listed("m")
            val error = LlmError.InvalidRequest("tools are not supported")
            provider.enqueueResponse(text("OK"))
            provider.enqueueResponse(LlmResponse.Failure(error))

            val report = run(DiagnosticScope.FULL)

            assertEquals(DiagnosticFinding.Failed(error), report.step(DiagnosticStep.TOOL_CALLING).finding)
        }

    @Test
    fun toolCallingIsSkippedWhenTheProfileTurnsItOff_orTheModelCannot() =
        runTest {
            listed("m")
            provider.enqueueResponse(text("OK"))
            val off = run(DiagnosticScope.FULL, draft.copy(toolCalling = draft.toolCalling.copy(mode = ToolCallingMode.DISABLED)))
            assertEquals(DiagnosticStatus.SKIPPED, off.status(DiagnosticStep.TOOL_CALLING))
            assertEquals(DiagnosticFinding.ToolsOffInProfile, off.step(DiagnosticStep.TOOL_CALLING).finding)

            provider.capabilities = FULL_TEST_CAPABILITIES.copy(toolCalling = Support.Unsupported("this model has no tools"))
            provider.enqueueResponse(text("OK"))
            val unsupported = run(DiagnosticScope.FULL)
            assertEquals(
                DiagnosticFinding.ToolsUnsupportedByModel("this model has no tools"),
                unsupported.step(DiagnosticStep.TOOL_CALLING).finding,
            )
            assertEquals(2, provider.requests.size)
        }

    @Test
    fun aDraftWithProblems_makesNoRequestAtAll() =
        runTest {
            val outcome = useCase()(draft.copy(baseUrl = "http://example.com/v1"), null, emptyMap(), DiagnosticScope.FULL)

            assertTrue((outcome as DiagnosticsOutcome.Invalid).problems.any { it is ProfileProblem.BaseUrl })
            verify(exactly = 0) { factory.create(any()) }
        }
}
