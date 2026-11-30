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

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.domain.providers.DiagnosticFinding
import com.example.appfunctions.agent.domain.providers.DiagnosticStatus
import com.example.appfunctions.agent.domain.providers.DiagnosticStep
import com.example.appfunctions.agent.domain.providers.TestOutcome
import com.example.appfunctions.agent.llm.core.GenerationParameter
import com.example.appfunctions.agent.ui.common.toUiText

@StringRes
fun DiagnosticStep.titleRes(): Int =
    when (this) {
        DiagnosticStep.REACHABILITY -> R.string.provider_diag_step_reachability
        DiagnosticStep.AUTHENTICATION -> R.string.provider_diag_step_authentication
        DiagnosticStep.MODEL -> R.string.provider_diag_step_model
        DiagnosticStep.COMPLETION -> R.string.provider_diag_step_completion
        DiagnosticStep.TOOL_CALLING -> R.string.provider_diag_step_tool_calling
    }

@StringRes
fun DiagnosticStatus.labelRes(): Int =
    when (this) {
        DiagnosticStatus.PASSED -> R.string.provider_diag_status_passed
        DiagnosticStatus.WARNING -> R.string.provider_diag_status_warning
        DiagnosticStatus.FAILED -> R.string.provider_diag_status_failed
        DiagnosticStatus.SKIPPED -> R.string.provider_diag_status_skipped
        DiagnosticStatus.NOT_RUN -> R.string.provider_diag_status_not_run
    }

@StringRes
fun TestOutcome.labelRes(): Int =
    when (this) {
        TestOutcome.PASSED -> R.string.provider_last_test_passed
        TestOutcome.WARNING -> R.string.provider_last_test_warning
        TestOutcome.FAILED -> R.string.provider_last_test_failed
    }

@StringRes
private fun GenerationParameter.labelRes(): Int =
    when (this) {
        GenerationParameter.TEMPERATURE -> R.string.provider_temperature
        GenerationParameter.TOP_P -> R.string.provider_top_p
        GenerationParameter.MAX_OUTPUT_TOKENS -> R.string.provider_max_output_tokens
        GenerationParameter.REASONING_EFFORT -> R.string.provider_reasoning_effort
        GenerationParameter.SERVICE_TIER -> R.string.provider_diag_param_service_tier
        GenerationParameter.PARALLEL_TOOL_CALLS -> R.string.provider_parallel_tool_calls
        GenerationParameter.STREAM_USAGE -> R.string.provider_diag_param_stream_usage
    }

/** What to tell the person about a step's outcome, and what to do about it. */
@Composable
fun DiagnosticFinding.text(): String =
    when (this) {
        is DiagnosticFinding.Failed -> error.toUiText().resolve()
        DiagnosticFinding.ListingUnavailable -> stringResource(R.string.provider_diag_listing_unavailable)
        DiagnosticFinding.NoModelChosen -> stringResource(R.string.provider_diag_no_model)
        is DiagnosticFinding.ModelNotListed -> stringResource(R.string.provider_diag_model_not_listed, model)
        DiagnosticFinding.AcceptedByCompletion -> stringResource(R.string.provider_diag_accepted_by_completion)
        DiagnosticFinding.NoTextInReply -> stringResource(R.string.provider_diag_no_text)
        is DiagnosticFinding.ParametersIgnored -> {
            val names = parameters.map { stringResource(it.labelRes()) }
            stringResource(R.string.provider_diag_parameters_ignored, names.joinToString())
        }
        DiagnosticFinding.EarlierStepFailed -> stringResource(R.string.provider_diag_earlier_failed)
        DiagnosticFinding.ToolsOffInProfile -> stringResource(R.string.provider_diag_tools_off)
        is DiagnosticFinding.ToolsUnsupportedByModel -> stringResource(R.string.provider_diag_tools_unsupported)
        DiagnosticFinding.ToolNotCalled -> stringResource(R.string.provider_diag_tool_not_called)
        is DiagnosticFinding.ToolCallMalformed -> stringResource(R.string.provider_diag_tool_malformed, calledName)
        DiagnosticFinding.ToolCallObserved -> stringResource(R.string.provider_diag_tool_ok)
        DiagnosticFinding.NotRequested -> stringResource(R.string.provider_diag_not_requested)
    }
