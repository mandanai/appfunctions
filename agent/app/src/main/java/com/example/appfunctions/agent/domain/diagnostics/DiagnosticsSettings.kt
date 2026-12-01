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
package com.example.appfunctions.agent.domain.diagnostics

import kotlinx.serialization.Serializable

/** What diagnostics record and for how long; the limits keep the trace store from growing without bound. */
@Serializable
data class DiagnosticsSettings(
    val enabled: Boolean = true,
    val retentionDays: Int = DEFAULT_RETENTION_DAYS,
    val maxRuns: Int = DEFAULT_MAX_RUNS,
) {
    /** These settings with every value brought within what is allowed, so a stored or typed value can't disable retention. */
    fun validated(): DiagnosticsSettings =
        copy(
            retentionDays = retentionDays.coerceIn(MIN_RETENTION_DAYS, MAX_RETENTION_DAYS),
            maxRuns = maxRuns.coerceIn(MIN_RUNS, MAX_RUNS),
        )

    val retentionMillis: Long get() = retentionDays * MILLIS_PER_DAY

    companion object {
        const val DEFAULT_RETENTION_DAYS = 7
        const val MIN_RETENTION_DAYS = 1
        const val MAX_RETENTION_DAYS = 30
        const val DEFAULT_MAX_RUNS = 200
        const val MIN_RUNS = 20
        const val MAX_RUNS = 1_000
        const val MAX_EVENTS_PER_RUN = 300
        private const val MILLIS_PER_DAY = 86_400_000L
    }
}
