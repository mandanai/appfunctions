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
package com.example.appfunctions.agent.ui.contracts

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.ui.screens.tools.ToolExposureUiState

/**
 * Mandatory interface contract for Tool Exposure screen layouts.
 * Both Mobile and TV implementations MUST conform to this contract.
 */
interface ToolExposureScreenLayout {
    @Composable
    fun Content(
        uiState: ToolExposureUiState,
        onBack: () -> Unit,
        onAllowlistOnlyChange: (Boolean) -> Unit,
        onPackageAllowedChange: (String, Boolean) -> Unit,
        onFunctionOfferedChange: (ToolRef, Boolean) -> Unit,
        onProfileSelected: (String) -> Unit,
        onToggleExpanded: (ToolRef) -> Unit,
        onRefresh: () -> Unit,
        modifier: Modifier,
    )
}
