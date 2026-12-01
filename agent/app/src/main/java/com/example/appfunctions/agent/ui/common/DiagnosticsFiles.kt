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
package com.example.appfunctions.agent.ui.common

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Writes [text] to the document the person picked at [uri]; false when it could not be written. */
suspend fun writeTextTo(
    context: Context,
    uri: Uri,
    text: String,
): Boolean =
    try {
        withContext(Dispatchers.IO) {
            val stream = context.contentResolver.openOutputStream(uri, "wt")
            stream?.use { it.write(text.toByteArray(Charsets.UTF_8)) } != null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        false
    } catch (e: SecurityException) {
        false
    }
