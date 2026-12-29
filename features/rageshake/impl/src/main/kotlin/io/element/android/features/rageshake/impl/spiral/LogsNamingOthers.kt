/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.rageshake.impl.spiral

import android.content.Context
import io.element.android.features.rageshake.api.logs.LOG_DIRECTORY_NAME
import timber.log.Timber
import java.io.File
import java.io.IOException

/**
 * The log files from before the SDK wrote other people's Matrix IDs as codes (Kotlin SDK spiral.15, 1.0.1): they name whoever the person
 * talked to for up to a week, and a person can mail them. The first start that writes codes takes them all away, once, whatever account's
 * or server's folder they are in.
 *
 * They are moved out of the log folder first, in one step that is there before the SDK opens its file: it would go on in the file of this
 * hour. From then on nothing that reads the logs finds them, however long the deletion takes or fails.
 */
internal class LogsNamingOthers(cacheDirectory: File, keptDirectory: File) {
    constructor(context: Context) : this(cacheDirectory = context.cacheDir, keptDirectory = context.noBackupFilesDir)

    private val logs = File(cacheDirectory, LOG_DIRECTORY_NAME)
    private val setAside = File(cacheDirectory, SET_ASIDE_DIRECTORY_NAME)

    /** Not in the cache, which the system may empty: the logs written since would go with the next start. */
    private val done = File(keptDirectory, DONE_FILE_NAME)

    /** Before the SDK is told where to write. */
    fun setAside() {
        if (done.exists()) return
        // One moved already, by a start that ended before it could say so: what is in the log folder now was written since
        val isGone = setAside.exists() || !logs.exists() || logs.renameTo(setAside) || isEmptiedInPlace()
        if (!isGone) return
        try {
            done.createNewFile()
        } catch (_: IOException) {
            // The next start takes the logs once more, and these name nobody: nothing is lost but a day of logs
        }
    }

    /** A folder that can't be moved may not be deleted either; its files are what matters. */
    private fun isEmptiedInPlace(): Boolean = logs.deleteRecursively() || logs.walk().none { it.isFile }

    /** At every start: files that couldn't be deleted at one are tried again at the next. */
    fun delete() {
        if (setAside.exists() && !setAside.deleteRecursively()) Timber.w("The log files from before aren't all deleted; trying again at the next start")
    }

    companion object {
        const val SET_ASIDE_DIRECTORY_NAME = "logs-naming-others"
        const val DONE_FILE_NAME = "spiral-logs-name-nobody"
    }
}
