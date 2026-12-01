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
package com.example.appfunctions.agent.data

import android.content.Context
import android.util.Log
import com.example.appfunctions.agent.domain.policy.AppFunctionDataPolicy
import com.example.appfunctions.agent.domain.policy.DataRule
import com.example.appfunctions.agent.domain.policy.MetadataLevel
import com.example.appfunctions.agent.domain.policy.ResultLevel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.FileNotFoundException
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** The limits on AppFunctions data that the developers of the agent ship with it; the person can only add to these. */
fun interface BundledDataPolicySource {
    suspend fun policy(): AppFunctionDataPolicy

    companion object {
        val NONE = BundledDataPolicySource { AppFunctionDataPolicy.OPEN }
    }
}

/**
 * Reads [ASSET] once. A missing file means no limits were shipped. A file that is there but can't be
 * read is a mistake in a security control, so it limits everything rather than nothing.
 */
@Singleton
class AssetBundledDataPolicySource
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : BundledDataPolicySource {
        private val mutex = Mutex()
        private var cached: AppFunctionDataPolicy? = null

        override suspend fun policy(): AppFunctionDataPolicy =
            mutex.withLock {
                cached ?: withContext(Dispatchers.IO) { load() }.also { cached = it }
            }

        private fun load(): AppFunctionDataPolicy =
            try {
                AppFunctionDataPolicy.parse(context.assets.open(ASSET).bufferedReader().use { it.readText() })
            } catch (e: FileNotFoundException) {
                AppFunctionDataPolicy.OPEN
            } catch (e: IOException) {
                Log.w(TAG, "The bundled data-sharing policy could not be read; withholding everything (${e.javaClass.simpleName})")
                FAIL_CLOSED
            } catch (e: SerializationException) {
                Log.w(TAG, "The bundled data-sharing policy is malformed; withholding everything")
                FAIL_CLOSED
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "The bundled data-sharing policy is malformed; withholding everything")
                FAIL_CLOSED
            }

        companion object {
            const val ASSET = "appfunction_data_policy.json"
            private const val TAG = "BundledDataPolicy"

            val FAIL_CLOSED =
                AppFunctionDataPolicy(
                    default = DataRule(metadata = MetadataLevel.NONE, results = ResultLevel.STATUS_ONLY),
                    disabledInternalTools = setOf("getCurrentLocation", "geocodeAddress", "generateImage"),
                )
        }
    }
