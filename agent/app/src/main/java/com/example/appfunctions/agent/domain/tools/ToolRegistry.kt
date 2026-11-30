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
 * The tools declared to the model and the only way back from a wire name to a function: a name the
 * registry doesn't know resolves to nothing, so the model can't name an arbitrary package or
 * function.
 *
 * Aliases are fixed once assigned. [append] never renames a tool the model has already seen, even
 * if a later tool would have claimed the same readable name.
 */
class ToolRegistry private constructor(
    val policy: ToolNamingPolicy,
    val declarations: List<ToolDeclaration>,
    val rejected: List<RejectedTool>,
    val excluded: List<ExcludedTool>,
) {
    private val byAlias: Map<String, ToolDeclaration> = declarations.associateBy { it.alias }
    private val byRef: Map<ToolRef, ToolDeclaration> = declarations.associateBy { it.ref }

    fun resolve(wireName: String): ToolDeclaration? = byAlias[wireName]

    fun declarationFor(ref: ToolRef): ToolDeclaration? = byRef[ref]

    fun aliasFor(ref: ToolRef): String? = byRef[ref]?.alias

    operator fun contains(ref: ToolRef): Boolean = ref in byRef

    /** Adds [candidates] whose refs aren't declared yet, giving each a name no declared tool has. */
    fun append(candidates: Collection<ToolCandidate>): ToolRegistry {
        val used = byAlias.keys.toMutableSet()
        val added = mutableListOf<ToolDeclaration>()
        val newlyRejected = mutableListOf<RejectedTool>()
        for (candidate in candidates.distinctBy { it.ref }.sortedBy { it.ref }) {
            if (candidate.ref in byRef) continue
            val base = ToolAliasGenerator.baseAlias(candidate.ref, policy)
            val alias = base.takeIf { it !in used } ?: hashedAlias(base, candidate.ref, policy, used)
            if (alias == null) {
                newlyRejected += noAlias(candidate.ref)
                continue
            }
            used += alias
            added += ToolDeclaration(alias, candidate)
        }
        return ToolRegistry(policy, declarations + added, rejected + newlyRejected, excluded)
    }

    fun withRejected(more: Collection<RejectedTool>): ToolRegistry = ToolRegistry(policy, declarations, rejected + more, excluded)

    fun withExcluded(more: Collection<ExcludedTool>): ToolRegistry = ToolRegistry(policy, declarations, rejected, excluded + more)

    companion object {
        private val HASH_LENGTHS = listOf(ToolAliasGenerator.DEFAULT_HASH_LENGTH, 12, 16)

        fun empty(policy: ToolNamingPolicy): ToolRegistry = ToolRegistry(policy, emptyList(), emptyList(), emptyList())

        /**
         * Names every candidate. A readable name two tools would share goes to neither of them, except
         * to an internal or discovery tool, which keeps it. Both get the hashed form, so the names
         * don't depend on the order [candidates] arrive in; the declarations keep that order.
         */
        fun build(
            candidates: Collection<ToolCandidate>,
            policy: ToolNamingPolicy,
            rejected: List<RejectedTool> = emptyList(),
            excluded: List<ExcludedTool> = emptyList(),
        ): ToolRegistry {
            val ordered = candidates.distinctBy { it.ref }
            val sorted = ordered.sortedBy { it.ref }
            val bases = sorted.associate { it.ref to ToolAliasGenerator.baseAlias(it.ref, policy) }
            val plain = LinkedHashMap<ToolRef, String>()
            val needsHash = mutableListOf<ToolCandidate>()
            for ((base, group) in sorted.groupBy { bases.getValue(it.ref) }) {
                val reserved = group.filter { it.kind != ToolKind.APP_FUNCTION }
                val winner =
                    when {
                        group.size == 1 -> group.single()
                        reserved.size == 1 -> reserved.single()
                        else -> null
                    }
                if (winner != null) plain[winner.ref] = base
                needsHash += group.filter { it !== winner }
            }
            val used = plain.values.toMutableSet()
            val hashed = mutableMapOf<ToolRef, String>()
            val newlyRejected = mutableListOf<RejectedTool>()
            for (candidate in needsHash.sortedBy { it.ref }) {
                val alias = hashedAlias(bases.getValue(candidate.ref), candidate.ref, policy, used)
                if (alias == null) {
                    newlyRejected += noAlias(candidate.ref)
                    continue
                }
                used += alias
                hashed[candidate.ref] = alias
            }
            val declarations =
                ordered.mapNotNull { candidate ->
                    (plain[candidate.ref] ?: hashed[candidate.ref])?.let { ToolDeclaration(it, candidate) }
                }
            return ToolRegistry(policy, declarations, rejected + newlyRejected, excluded)
        }

        private fun hashedAlias(
            base: String,
            ref: ToolRef,
            policy: ToolNamingPolicy,
            used: Set<String>,
        ): String? =
            HASH_LENGTHS
                .asSequence()
                .map { ToolAliasGenerator.hashed(base, ref, policy, it) }
                .firstOrNull { it !in used }

        private fun noAlias(ref: ToolRef) =
            RejectedTool(ref, path = "name", typeName = null, reason = "No unique tool name could be generated")
    }
}
