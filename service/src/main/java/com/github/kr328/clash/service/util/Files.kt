package com.github.kr328.clash.service.util

import android.content.Context
import java.io.File

val Context.importedDir: File
    get() = filesDir.resolve("imported")

val Context.pendingDir: File
    get() = filesDir.resolve("pending")

val Context.processingDir: File
    get() = filesDir.resolve("processing")

/**
 * When the profile in this directory was last written. Applying or updating a
 * profile rewrites its config.yaml, so unlike walking the whole directory,
 * this does not depend on the number of provider files.
 */
val File.profileLastModified: Long?
    get() {
        if (!exists())
            return null

        return resolve("config.yaml").lastModified().takeIf { it > 0 } ?: lastModified()
    }