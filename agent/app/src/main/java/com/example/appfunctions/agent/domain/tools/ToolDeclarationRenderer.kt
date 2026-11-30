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

/** Renders a [ToolDeclaration] in one provider's function-declaration dialect. */
interface ToolDeclarationRenderer<T> {
    /** The declaration under its alias; [strict] asks for the provider's strict schema form, where it has one. */
    fun render(
        declaration: ToolDeclaration,
        strict: Boolean = false,
    ): T
}
