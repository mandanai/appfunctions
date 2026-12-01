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
package com.example.appfunctions.agent.domain.appfunction

import android.net.Uri

/**
 * The only app-private files the agent shares with other apps: images it generates and files it
 * downloads, both kept in cache subdirectories that mirror `res/xml/file_paths.xml`.
 */
object ShareableFileUris {
    const val IMAGES_DIR = "images"
    const val FILE_REFERENCES_DIR = "file_references"

    private val SHAREABLE_ROOTS = setOf(IMAGES_DIR, FILE_REFERENCES_DIR)

    fun authority(packageName: String) = "$packageName.fileprovider"

    /**
     * True only for a `content://` URI on this app's own FileProvider that points inside a
     * shareable directory. Anything else (other authorities, `datastore/`, `databases/`, traversal
     * segments) must never receive a URI grant.
     */
    fun isShareable(
        uri: Uri,
        packageName: String,
    ): Boolean {
        if (uri.scheme != "content" || uri.authority != authority(packageName)) return false
        val segments = (uri.path ?: return false).split('/').filter { it.isNotEmpty() }
        if (segments.size < 2 || segments.first() !in SHAREABLE_ROOTS) return false
        return segments.none { it == "." || it == ".." || it.contains('\\') }
    }
}
