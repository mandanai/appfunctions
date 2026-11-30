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

import kotlinx.serialization.Serializable

@Serializable
enum class SideEffect {
    /** Running it may change something outside the agent, so it is never repeated or run beside others unasked. */
    SIDE_EFFECTING,

    /** It only reads, so a call that did not finish can safely be made again. */
    READ_ONLY,
}

/**
 * How the agent treats calls to one function. AppFunctions declare nothing about side effects, so
 * the default is the cautious one: side-effecting, run alone, run without asking.
 *
 * @property parallelSafe Whether the call may run beside other calls of one message; only read-only functions count.
 * @property requiresConfirmation Whether the person must approve each call first.
 * @property idempotencyKeyParameter A string parameter of the function that takes a key identifying the call, so the
 *   app can recognise a repeat. It is only filled in when named here; no parameter is ever guessed.
 */
@Serializable
data class ToolPolicy(
    val sideEffect: SideEffect = SideEffect.SIDE_EFFECTING,
    val parallelSafe: Boolean = false,
    val requiresConfirmation: Boolean = false,
    val idempotencyKeyParameter: String? = null,
) {
    val isSideEffecting: Boolean get() = sideEffect == SideEffect.SIDE_EFFECTING

    /** Whether this call may run beside others of its message. */
    val runsInParallel: Boolean get() = sideEffect == SideEffect.READ_ONLY && parallelSafe && !requiresConfirmation

    companion object {
        val DEFAULT = ToolPolicy()

        /** What the agent's own tools do: they read or build things for the agent, and never run beside another call. */
        val AGENT_TOOL = ToolPolicy(sideEffect = SideEffect.READ_ONLY)
    }
}

/** The person's overrides of [ToolPolicy.DEFAULT], by function. */
data class ToolPolicySettings(val overrides: Map<ToolRef, ToolPolicy> = emptyMap())

/** Decides the policy of each declared tool; the agent's own tools are classified here and can't be overridden. */
class ToolPolicyResolver(private val settings: ToolPolicySettings = ToolPolicySettings()) {
    fun policyFor(declaration: ToolDeclaration): ToolPolicy =
        when (declaration.kind) {
            ToolKind.APP_FUNCTION -> settings.overrides[declaration.ref] ?: ToolPolicy.DEFAULT
            // Discovery changes the tools declared mid-batch, so it never runs beside other calls.
            ToolKind.DISCOVERY, ToolKind.INTERNAL -> ToolPolicy.AGENT_TOOL
        }

    companion object {
        val DEFAULT = ToolPolicyResolver()
    }
}
