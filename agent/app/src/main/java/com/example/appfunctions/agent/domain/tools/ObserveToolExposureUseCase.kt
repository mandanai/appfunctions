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

import android.content.Context
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import com.example.appfunctions.agent.data.AgentInternalTools
import com.example.appfunctions.agent.data.AppFunctionCatalogRepository
import com.example.appfunctions.agent.data.CatalogSnapshot
import com.example.appfunctions.agent.data.LlmProviderName
import com.example.appfunctions.agent.data.SettingsRepository
import com.example.appfunctions.agent.domain.providers.ManageProviderProfilesUseCase
import com.example.appfunctions.agent.domain.providers.ProviderProfileItem
import com.example.appfunctions.agent.llm.configuration.ProviderProfile
import com.example.appfunctions.agent.llm.configuration.ToolCallingMode
import com.example.appfunctions.agent.llm.gemini.GeminiToolRenderer
import com.example.appfunctions.agent.llm.openai.OpenAiToolRenderer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject

/**
 * Describes every discovered function as the model would be offered it by a profile: its status, its
 * declaration in the profile's dialect, and what the profile's budget leaves room for. It builds
 * the tool set the way a request does, so the preview is what a request would carry.
 */
class ObserveToolExposureUseCase
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val catalog: AppFunctionCatalogRepository,
        private val settingsRepository: SettingsRepository,
        private val manageProfiles: ManageProviderProfilesUseCase,
        private val observeToolPolicyResolver: ObserveToolPolicyResolverUseCase,
        private val agentInternalTools: AgentInternalTools,
        private val buildToolSet: BuildToolSetUseCase,
        private val geminiRenderer: GeminiToolRenderer,
        private val openAiRenderer: OpenAiToolRenderer,
    ) {
        private class Sources(
            val snapshot: CatalogSnapshot,
            val settings: ToolExposureSettings,
            val disconnected: Set<String>,
            val pinned: Set<String>,
            val resolver: ToolPolicyResolver,
        )

        /** [selectedProfileId] picks the profile to preview; null or unknown means the active one. */
        operator fun invoke(selectedProfileId: Flow<String?>): Flow<ToolInspection> {
            val sources =
                combine(
                    catalog.snapshots,
                    settingsRepository.toolExposure,
                    settingsRepository.disconnectedApps,
                    settingsRepository.pinnedApps,
                    observeToolPolicyResolver(),
                ) { snapshot, settings, disconnected, pinned, resolver -> Sources(snapshot, settings, disconnected, pinned, resolver) }
            return combine(
                sources,
                settingsRepository.progressiveToolDisclosure,
                manageProfiles.observeItems(),
                selectedProfileId,
            ) { source, progressive, profiles, selected -> inspect(source, progressive, profiles, selected) }
                .flowOn(Dispatchers.Default)
        }

        private suspend fun inspect(
            source: Sources,
            progressive: Boolean,
            profiles: List<ProviderProfileItem>,
            selectedId: String?,
        ): ToolInspection {
            val profile =
                (
                    profiles.firstOrNull {
                        it.profile.id == selectedId
                    } ?: profiles.firstOrNull { it.isActive } ?: profiles.firstOrNull()
                )?.profile
            val snapshot = source.snapshot
            val enabledExternal = snapshot.functions.filter { snapshot.isEnabled(it) }
            val internal = agentInternalTools.getInternalToolsMetadata(agentInternalTools.isImageGenerationAvailable()).map { it.first }
            val offered = enabledExternal + internal

            val inspectedProfiles = profiles.map { InspectedProfile(it.profile.id, it.profile.displayName, it.isActive) }
            val base =
                ToolInspection(
                    settings = source.settings,
                    profiles = inspectedProfiles,
                    selectedProfileId = profile?.id,
                    progressiveToolDisclosure = progressive,
                    refreshedAtMillis = snapshot.refreshedAtMillis,
                    error = snapshot.error,
                    isLoaded = true,
                )
            val groups = groupByApp(snapshot, source, internal)
            if (profile == null) {
                return base.copy(apps = groups.map { it.toApp(source, emptyMap(), emptyMap(), snapshot, null) })
            }

            val dialect = dialectFor(profile)
            val sizeOf = { declaration: ToolDeclaration, strict: Boolean -> dialect.render(declaration, strict).toString().length }
            val budget = ToolBudget(profile.toolCalling.maxTools, profile.toolCalling.maxToolMetadataChars)
            val strictRequested = dialect.strictSupported
            val everything = buildToolSet.build(offered, dialect.naming, ToolSetOptions(strictSchemas = strictRequested, sizeOf = sizeOf))
            val actual =
                buildToolSet.build(
                    offered,
                    dialect.naming,
                    ToolSetOptions(
                        exposure = ToolExposurePolicy(source.settings, source.disconnected),
                        strictSchemas = strictRequested,
                        budget = budget,
                        priority = ToolPriority(null, source.pinned),
                        sizeOf = sizeOf,
                    ),
                )
            val toolCallingEnabled = profile.toolCalling.mode == ToolCallingMode.AUTO
            val details = details(everything, actual, dialect, strictRequested)
            return base.copy(
                apps =
                    groups.map {
                        it.toApp(
                            source,
                            details,
                            actual.registry.excluded.associate {
                                    e ->
                                e.ref to e.reason
                            },
                            snapshot,
                            actual,
                        )
                    },
                budget = budget,
                usage = actual.usage,
                strictRequested = strictRequested,
                toolCallingEnabled = toolCallingEnabled,
                wouldFallBackToDiscovery = toolCallingEnabled && !progressive && actual.cutByBudget,
            )
        }

        private class Group(
            val packageName: String,
            val functions: List<AppFunctionMetadata>,
        )

        private fun groupByApp(
            snapshot: CatalogSnapshot,
            source: Sources,
            internal: List<AppFunctionMetadata>,
        ): List<Group> {
            val external =
                snapshot.functions.groupBy { it.packageName }.map {
                        (pkg, functions) ->
                    Group(pkg, functions.sortedBy { it.id })
                }
            val sorted = external.sortedBy { label(it.packageName).lowercase() }
            return if (internal.isEmpty()) sorted else sorted + Group(AgentInternalTools.INTERNAL_TOOL_PACKAGE, internal.sortedBy { it.id })
        }

        private fun label(packageName: String): String =
            try {
                val packageManager = context.packageManager
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
            } catch (e: Exception) {
                packageName
            }

        /** How each function looks as declared; one the settings or budget keep out is described from the unrestricted set. */
        private fun details(
            everything: ToolSet,
            actual: ToolSet,
            dialect: Dialect,
            strictRequested: Boolean,
        ): Map<ToolRef, Detail> {
            val result = mutableMapOf<ToolRef, Detail>()
            for (declaration in everything.registry.declarations) {
                val shown = actual.registry.declarationFor(declaration.ref) ?: declaration
                val strictSet = if (actual.registry.declarationFor(declaration.ref) != null) actual else everything
                val eligible = declaration.ref in strictSet.strictEligible
                val violations = strictSet.strictViolations[declaration.ref].orEmpty()
                val rendered = dialect.render(shown, eligible)
                result[declaration.ref] =
                    Detail(
                        alias = shown.alias,
                        json = PRETTY.encodeToString(JsonObject.serializer(), rendered),
                        size = rendered.toString().length,
                        warnings = shown.warnings.map { "${it.path}: ${it.message}" },
                        strict =
                            when {
                                !strictRequested -> StrictStatus.NotRequested
                                eligible -> StrictStatus.Eligible
                                else -> StrictStatus.Ineligible(violations.firstOrNull()?.let { "${it.path}: ${it.message}" }.orEmpty())
                            },
                        rejected = null,
                        declaration = shown,
                    )
            }
            for (rejection in everything.registry.rejected) {
                result[rejection.ref] = Detail(null, null, null, emptyList(), StrictStatus.NotRequested, rejection.summary, null)
            }
            return result
        }

        private class Detail(
            val alias: String?,
            val json: String?,
            val size: Int?,
            val warnings: List<String>,
            val strict: StrictStatus,
            val rejected: String?,
            val declaration: ToolDeclaration?,
        )

        private fun Group.toApp(
            source: Sources,
            details: Map<ToolRef, Detail>,
            excluded: Map<ToolRef, ExclusionReason>,
            snapshot: CatalogSnapshot,
            actual: ToolSet?,
        ): InspectedApp {
            val isInternal = packageName == AgentInternalTools.INTERNAL_TOOL_PACKAGE
            return InspectedApp(
                packageName = packageName,
                label = if (isInternal) packageName else label(packageName),
                isConnected = packageName !in source.disconnected,
                isAllowed = packageName in source.settings.allowedPackages,
                isAgentTools = isInternal,
                functions =
                    functions.map { function ->
                        val ref = function.toToolRef()
                        val detail = details[ref]
                        val availability =
                            when {
                                !isInternal && !snapshot.isEnabled(function) -> ToolAvailability.SystemDisabled
                                detail?.rejected != null -> ToolAvailability.Rejected(detail.rejected)
                                actual == null -> ToolAvailability.Exposed
                                actual.registry.declarationFor(ref) != null -> ToolAvailability.Exposed
                                else -> ToolAvailability.Excluded(excluded[ref] ?: ExclusionReason.BUDGET)
                            }
                        val resolved = source.resolver.resolve(ref, if (isInternal) ToolKind.INTERNAL else ToolKind.APP_FUNCTION)
                        InspectedFunction(
                            ref = ref,
                            description = function.description,
                            availability = availability,
                            isHidden = ref in source.settings.hiddenFunctions,
                            alias = detail?.alias,
                            declarationJson = detail?.json,
                            sizeChars = detail?.size,
                            warnings = detail?.warnings.orEmpty(),
                            strict = detail?.strict ?: StrictStatus.NotRequested,
                            policy = resolved.policy,
                            classification = resolved.source,
                            needsConfirmation = resolved.needsConfirmation,
                            askedByRule = resolved.askedByRule,
                            alwaysAllowed = resolved.alwaysAllowed,
                            declaration = detail?.declaration,
                            keyParameters =
                                function.parameters.filter { it.dataType is AppFunctionStringTypeMetadata }.map { it.name },
                        )
                    },
            )
        }

        /** How a profile's provider names and writes tools. */
        private class Dialect(
            val naming: ToolNamingPolicy,
            val strictSupported: Boolean,
            private val renderer: ToolDeclarationRenderer<JsonObject>,
        ) {
            fun render(
                declaration: ToolDeclaration,
                strict: Boolean,
            ): JsonObject = renderer.render(declaration, strict)
        }

        private fun dialectFor(profile: ProviderProfile): Dialect =
            when (profile.providerType) {
                LlmProviderName.GEMINI -> Dialect(ToolNamingPolicy.GEMINI, strictSupported = false, geminiRenderer)
                LlmProviderName.OPENAI_COMPATIBLE ->
                    Dialect(ToolNamingPolicy.OPENAI_COMPATIBLE, profile.toolCalling.strictSchemas, openAiRenderer)
            }

        private companion object {
            val PRETTY = Json { prettyPrint = true }
        }
    }
