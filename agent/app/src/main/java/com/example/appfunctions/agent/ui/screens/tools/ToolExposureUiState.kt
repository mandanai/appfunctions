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
package com.example.appfunctions.agent.ui.screens.tools

import com.example.appfunctions.agent.domain.tools.FunctionFilter
import com.example.appfunctions.agent.domain.tools.InspectedApp
import com.example.appfunctions.agent.domain.tools.ToolInspection
import com.example.appfunctions.agent.domain.tools.ToolRef

/**
 * What the tool exposure screen shows; [expanded] are the functions whose details are open, and [visibleApps]
 * the apps and functions that match [query] and [filter].
 */
data class ToolExposureUiState(
    val inspection: ToolInspection = ToolInspection(),
    val expanded: Set<ToolRef> = emptySet(),
    val isRefreshing: Boolean = false,
    val query: String = "",
    val filter: FunctionFilter = FunctionFilter.ALL,
    val visibleApps: List<InspectedApp> = inspection.apps,
) {
    val isFiltering: Boolean get() = query.isNotBlank() || filter != FunctionFilter.ALL
}
