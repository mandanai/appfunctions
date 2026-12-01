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

import android.util.Log
import androidx.appfunctions.metadata.AppFunctionMetadata
import com.example.appfunctions.agent.data.AgentInternalTools
import com.example.appfunctions.agent.domain.policy.MetadataLevel
import javax.inject.Inject

/** Turns discovered functions into the [ToolSet] a request declares. */
class BuildToolSetUseCase
    @Inject
    constructor(
        private val mapper: AppFunctionSchemaMapper,
    ) {
        /**
         * Declares the functions of [tools] that [ToolSetOptions.exposure] permits and that map to a
         * schema, then drops what the budget has no room for, most important first.
         */
        fun build(
            tools: List<AppFunctionMetadata>,
            policy: ToolNamingPolicy,
            options: ToolSetOptions = ToolSetOptions(),
        ): ToolSet {
            val (permitted, excluded) = partition(tools, options.exposure)
            val (candidates, rejected) = map(permitted, options.exposure)
            val all = ToolRegistry.build(candidates, policy, rejected, excluded)
            val strict = assessStrict(all.declarations, options)
            val budget = options.budget
            if (budget == null) return toolSet(all, strict, options)

            val (kept, cut) = select(all.declarations, ToolUsage(), budget, options, strict.eligible)
            if (cut.isEmpty()) return toolSet(all, strict, options)
            Log.w(TAG, "Leaving out ${cut.size} tools that don't fit $budget")
            val fitted =
                ToolRegistry.build(
                    kept.map {
                        it.candidate
                    },
                    policy,
                    rejected,
                    excluded + cut.map { ExcludedTool(it.ref, ExclusionReason.BUDGET) },
                )
            return toolSet(fitted, strict, options)
        }

        /** Adds [tools] declared mid-turn; tools already in [toolSet] keep their names, and what doesn't fit the budget is left out. */
        fun append(
            toolSet: ToolSet,
            tools: List<AppFunctionMetadata>,
            options: ToolSetOptions = ToolSetOptions(),
        ): ToolSet {
            val (permitted, excluded) = partition(tools.filter { it.toToolRef() !in toolSet.registry }, options.exposure)
            val (candidates, rejected) = map(permitted, options.exposure)
            val withAll = toolSet.registry.append(candidates)
            val added = withAll.declarations.filter { it.ref !in toolSet.registry }
            val newStrict = assessStrict(added, options)
            val strict = Strict(toolSet.strictEligible + newStrict.eligible, toolSet.strictViolations + newStrict.violations)
            val budget = options.budget
            val registry =
                if (budget == null) {
                    withAll
                } else {
                    val (kept, cut) =
                        select(
                            added,
                            usageOf(toolSet.registry.declarations, options, strict.eligible),
                            budget,
                            options,
                            strict.eligible,
                        )
                    val keptRefs = kept.mapTo(mutableSetOf()) { it.ref }
                    if (cut.isNotEmpty()) Log.w(TAG, "Leaving out ${cut.size} tools that don't fit $budget")
                    toolSet.registry
                        .append(candidates.filter { it.ref in keptRefs })
                        .withExcluded(cut.map { ExcludedTool(it.ref, ExclusionReason.BUDGET) })
                }
            return toolSet(registry.withRejected(rejected).withExcluded(excluded), strict, options, toolSet.disclosureFallback)
        }

        private class Strict(
            val eligible: Set<ToolRef>,
            val violations: Map<ToolRef, List<ToolWarning>>,
        )

        private fun toolSet(
            registry: ToolRegistry,
            strict: Strict,
            options: ToolSetOptions,
            disclosureFallback: Boolean = false,
        ): ToolSet {
            val declared = registry.declarations.mapTo(mutableSetOf()) { it.ref }
            val eligible = strict.eligible.filterTo(mutableSetOf()) { it in declared }
            return ToolSet(
                registry = registry,
                strictEligible = eligible,
                strictViolations = strict.violations.filterKeys { it in declared },
                usage = usageOf(registry.declarations, options, eligible),
                disclosureFallback = disclosureFallback,
            )
        }

        private fun usageOf(
            declarations: List<ToolDeclaration>,
            options: ToolSetOptions,
            strictEligible: Set<ToolRef>,
        ): ToolUsage = ToolUsage(declarations.size, declarations.sumOf { options.sizeOf(it, it.ref in strictEligible) })

        /** The declarations that fit on top of [used], by priority, and those that don't. */
        private fun select(
            declarations: List<ToolDeclaration>,
            used: ToolUsage,
            budget: ToolBudget,
            options: ToolSetOptions,
            strictEligible: Set<ToolRef>,
        ): Pair<List<ToolDeclaration>, List<ToolDeclaration>> {
            val kept = mutableListOf<ToolDeclaration>()
            val cut = mutableListOf<ToolDeclaration>()
            var count = used.count
            var chars = used.chars
            for (declaration in declarations.sortedWith(options.priority.comparator())) {
                val size = options.sizeOf(declaration, declaration.ref in strictEligible)
                if (count + 1 <= budget.maxTools && chars + size <= budget.maxMetadataChars) {
                    kept += declaration
                    count++
                    chars += size
                } else {
                    cut += declaration
                }
            }
            val order = declarations.withIndex().associate { (index, declaration) -> declaration.ref to index }
            return kept.sortedBy { order.getValue(it.ref) } to cut.sortedBy { order.getValue(it.ref) }
        }

        private fun assessStrict(
            declarations: List<ToolDeclaration>,
            options: ToolSetOptions,
        ): Strict {
            if (!options.strictSchemas) return Strict(emptySet(), emptyMap())
            val eligible = mutableSetOf<ToolRef>()
            val violations = mutableMapOf<ToolRef, List<ToolWarning>>()
            for (declaration in declarations) {
                when (val check = StrictSchemaCheck.check(declaration.input)) {
                    StrictCheck.Eligible -> eligible += declaration.ref
                    is StrictCheck.Ineligible -> {
                        violations[declaration.ref] = check.violations
                        Log.w(TAG, "${declaration.ref.key} is sent without strict schemas: ${check.violations.first().message}")
                    }
                }
            }
            return Strict(eligible, violations)
        }

        private fun partition(
            tools: List<AppFunctionMetadata>,
            exposure: ToolExposurePolicy,
        ): Pair<List<AppFunctionMetadata>, List<ExcludedTool>> {
            val excluded = mutableListOf<ExcludedTool>()
            val permitted =
                tools.filter { tool ->
                    val reason = exposure.denial(tool.toToolRef())
                    if (reason != null) excluded += ExcludedTool(tool.toToolRef(), reason)
                    reason == null
                }
            return permitted to excluded
        }

        private fun map(
            tools: List<AppFunctionMetadata>,
            exposure: ToolExposurePolicy,
        ): Pair<List<ToolCandidate>, List<RejectedTool>> {
            val candidates = mutableListOf<ToolCandidate>()
            val rejected = mutableListOf<RejectedTool>()
            for (tool in tools) {
                when (val mapping = mapper.map(tool, kindOf(tool))) {
                    is ToolMapping.Mapped ->
                        candidates +=
                            mapping.candidate.let {
                                if (exposure.metadataLevel(
                                        it.ref,
                                    ) == MetadataLevel.MINIMAL
                                ) {
                                    it.withoutDescriptions()
                                } else {
                                    it
                                }
                            }
                    is ToolMapping.Rejected -> {
                        Log.w(TAG, "Not exposing ${tool.packageName}/${tool.id}: ${mapping.rejection.summary}")
                        rejected += mapping.rejection
                    }
                }
            }
            return candidates to rejected
        }

        private fun kindOf(tool: AppFunctionMetadata): ToolKind =
            when {
                AgentInternalTools.isToolDiscoveryTool(tool) -> ToolKind.DISCOVERY
                tool.packageName == AgentInternalTools.INTERNAL_TOOL_PACKAGE -> ToolKind.INTERNAL
                else -> ToolKind.APP_FUNCTION
            }

        private companion object {
            const val TAG = "BuildToolSetUseCase"
        }
    }
