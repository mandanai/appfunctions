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

/**
 * What running a function can do. It is only ever set locally, by the person or by the agent's bundled
 * classifications: never inferred from the function's description, the model's output or a tool result.
 */
@Serializable
enum class RiskCategory {
    /** It only reads, so a call that did not finish can safely be made again. */
    READ_ONLY,

    /** It changes something the person can undo, such as a setting or a draft. */
    STATE_CHANGING,

    /** It reaches other people or exposes personal data, such as sending a message or sharing a file. */
    SENSITIVE,

    /** It can't be undone, or costs money: deleting records, purchases, orders, account changes, payments. */
    DESTRUCTIVE,

    /** Nobody has classified it; it is treated as consequential. */
    UNKNOWN,
    ;

    /** Whether running it may change something outside the agent, so it is never repeated or run beside others unasked. */
    val isSideEffecting: Boolean get() = this != READ_ONLY
}

/**
 * How the agent treats calls to one function. AppFunctions declare nothing trustworthy about side
 * effects, so the default is the cautious one: unclassified, run alone, and asked about first.
 *
 * @property parallelSafe Whether the call may run beside other calls of one message; only read-only functions count.
 * @property requiresConfirmation Whether the person must approve every call, whatever [risk] the rules apply to.
 * @property idempotencyKeyParameter A string parameter of the function that takes a key identifying the call, so the
 *   app can recognise a repeat. It is only filled in when named here; no parameter is ever guessed.
 * @property note What a call does, in the words of whoever classified it; shown when the person is asked.
 */
data class ToolPolicy(
    val risk: RiskCategory = RiskCategory.UNKNOWN,
    val parallelSafe: Boolean = false,
    val requiresConfirmation: Boolean = false,
    val idempotencyKeyParameter: String? = null,
    val note: String? = null,
) {
    val isSideEffecting: Boolean get() = risk.isSideEffecting

    companion object {
        val DEFAULT = ToolPolicy()

        /** What the agent's own tools do: they read or build things for the agent, and never run beside another call. */
        val AGENT_TOOL = ToolPolicy(risk = RiskCategory.READ_ONLY)
    }
}

/** Where a function's [ToolPolicy] came from. */
enum class ClassificationSource {
    /** One of the agent's own tools, classified in code. */
    AGENT,

    /** Set by the person on this device. */
    USER,

    /** Shipped with the agent by its developers. */
    BUNDLED,

    /** Nobody classified it. */
    NONE,
}

/**
 * Which risk categories are asked about before a call runs. [UNKNOWN][RiskCategory.UNKNOWN],
 * [SENSITIVE][RiskCategory.SENSITIVE] and [DESTRUCTIVE][RiskCategory.DESTRUCTIVE] always are; the only ways
 * not to be asked about a function are to classify it as something else or to always allow it.
 */
@Serializable
data class ConfirmationRules(
    val readOnly: Boolean = false,
    val stateChanging: Boolean = true,
) {
    fun requires(risk: RiskCategory): Boolean =
        when (risk) {
            RiskCategory.READ_ONLY -> readOnly
            RiskCategory.STATE_CHANGING -> stateChanging
            RiskCategory.SENSITIVE, RiskCategory.DESTRUCTIVE, RiskCategory.UNKNOWN -> true
        }

    companion object {
        val ALWAYS_CONFIRMED = setOf(RiskCategory.SENSITIVE, RiskCategory.DESTRUCTIVE, RiskCategory.UNKNOWN)
    }
}

/** The policy a call runs under, and whether the person must approve it first. */
data class ResolvedPolicy(
    val policy: ToolPolicy,
    val source: ClassificationSource,
    val needsConfirmation: Boolean,
    /** Whether the confirmation rules ask about this risk, whatever the function's own setting says. */
    val askedByRule: Boolean = false,
    /** Whether the person chose to always allow this function, which skips [needsConfirmation] whatever its risk. */
    val alwaysAllowed: Boolean = false,
) {
    val risk: RiskCategory get() = policy.risk
    val isSideEffecting: Boolean get() = policy.isSideEffecting

    /** Whether this call may run beside others of its message; a call that must be approved never does. */
    val runsInParallel: Boolean get() = risk == RiskCategory.READ_ONLY && policy.parallelSafe && !needsConfirmation
}

/** The person's classifications of functions, which win over the bundled ones, and the functions they always allow. */
data class ToolPolicySettings(
    val overrides: Map<ToolRef, ToolPolicy> = emptyMap(),
    val alwaysAllowed: Set<ToolRef> = emptySet(),
)

/**
 * Decides the policy of each declared tool from local configuration only: the person's overrides, then
 * the bundled classifications, then [ToolPolicy.DEFAULT]. It is given a function's identity and nothing
 * the function or the model wrote, so no description or output can change the outcome. The agent's own
 * tools are classified here and can't be overridden.
 */
class ToolPolicyResolver(
    private val settings: ToolPolicySettings = ToolPolicySettings(),
    private val bundled: Map<ToolRef, ToolPolicy> = emptyMap(),
    private val rules: ConfirmationRules = ConfirmationRules(),
) {
    fun resolve(
        ref: ToolRef,
        kind: ToolKind,
    ): ResolvedPolicy =
        when (kind) {
            ToolKind.APP_FUNCTION -> {
                val user = settings.overrides[ref]
                val shipped = bundled[ref]
                val (policy, source) =
                    when {
                        user != null -> user to ClassificationSource.USER
                        shipped != null -> shipped to ClassificationSource.BUNDLED
                        else -> ToolPolicy.DEFAULT to ClassificationSource.NONE
                    }
                val byRule = rules.requires(policy.risk)
                val allowed = ref in settings.alwaysAllowed
                ResolvedPolicy(
                    policy,
                    source,
                    needsConfirmation = !allowed && (byRule || policy.requiresConfirmation),
                    askedByRule = byRule,
                    alwaysAllowed = allowed,
                )
            }
            // Discovery changes the tools declared mid-batch, so it never runs beside other calls.
            ToolKind.DISCOVERY, ToolKind.INTERNAL -> ResolvedPolicy(ToolPolicy.AGENT_TOOL, ClassificationSource.AGENT, false)
        }

    companion object {
        val DEFAULT = ToolPolicyResolver()
    }
}
