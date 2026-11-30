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
package com.example.appfunctions.agent.domain.tools

/**
 * The tools one request declares to the model, named once for it. [strictEligible] are the tools
 * that may be sent with strict schemas.
 */
data class ToolSet(
    val registry: ToolRegistry,
    val strictEligible: Set<ToolRef> = emptySet(),
) {
    val isEmpty: Boolean get() = registry.declarations.isEmpty()

    companion object {
        /** Declares nothing, so the naming policy never comes into play. */
        val NONE = ToolSet(ToolRegistry.empty(ToolNamingPolicy.GEMINI))
    }
}
