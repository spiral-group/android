/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.report

import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDate
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

/**
 * The app's log files zipped into one file, for a person to mail to support (1.0.5, operator 2026-12-18, «Лист із файлом»; iOS
 * `SpiralLogArchive`). The logs are the Rust SDK's rotating files, which Element's tracing setup writes in every build: a release
 * build at `info`, for 7 days and at most 100 MB (`RustTracingService`), as iOS's.
 */
internal object SpiralLogArchive {
    /** The most an archive may weigh: mail's usual attachment limit is 20 to 25 MB. */
    const val MAX_ARCHIVE_BYTES: Long = 18L * 1024 * 1024

    /** How long an archive may stay once made: a mail app reads it within this, and the session's start sweeps it after. */
    val LEFTOVER_AGE: Duration = 1.days

    /** The prefix of every folder [make] creates, so the next archive can sweep what a killed run left. */
    const val WORK_DIRECTORY_PREFIX = "spiral-log-report-"

    /** Element's rageshake saves the logcat beside the logs; it isn't one of them. */
    private const val LOGCAT_FILE = "logcat.log"
    private const val LOG_SUFFIX = ".log"

    // A zip's end record, and per entry its central directory header without the name
    private const val END_RECORD_BYTES = 22
    private const val CENTRAL_HEADER_BYTES = 46

    /** No log file could be read: an empty archive is never sent. */
    class NoLogFilesException : IOException("No log file to archive")

    /** The log files in [directory], newest first. */
    fun logFiles(directory: File): List<File> = directory.listFiles().orEmpty()
        .filter { it.isFile && it.name.endsWith(LOG_SUFFIX) && it.name != LOGCAT_FILE }
        .sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })

    /**
     * Zips [logFiles] (newest first) into `Spiral-logs-<date>.zip` in a folder of its own in [parent]. Over [maxBytes], the oldest files
     * are left out until it fits; the newest one always stays. A file that can't be read (rotated away meanwhile) is left out. Earlier
     * archives left in [parent] are removed first.
     */
    fun make(logFiles: List<File>, parent: File, maxBytes: Long = MAX_ARCHIVE_BYTES, date: LocalDate = LocalDate.now()): File {
        removeAll(parent)
        val workDirectory = File(parent, WORK_DIRECTORY_PREFIX + UUID.randomUUID())
        if (!workDirectory.mkdirs()) throw IOException("The log report's folder couldn't be made")
        val archive = File(workDirectory, "Spiral-logs-$date.zip")
        try {
            val fitted = zip(logFiles, archive, maxBytes)
            if (fitted.isEmpty()) throw NoLogFilesException()
            Timber.i("The log report holds ${fitted.size} of ${logFiles.size} log files, ${archive.length()} bytes")
        } catch (e: Exception) {
            workDirectory.deleteRecursively()
            throw e
        }
        return archive
    }

    /** Removes the folders [make] left in [parent] longer ago than [LEFTOVER_AGE]: at the session's start, a report from days ago goes. */
    fun removeOld(parent: File, now: Long = System.currentTimeMillis()) {
        parent.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith(WORK_DIRECTORY_PREFIX) && now - it.lastModified() > LEFTOVER_AGE.inWholeMilliseconds }
            .forEach { it.deleteRecursively() }
    }

    /** Removes every folder [make] left in [parent]. */
    fun removeAll(parent: File) {
        parent.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith(WORK_DIRECTORY_PREFIX) }
            .forEach { it.deleteRecursively() }
    }

    /**
     * Writes the newest files that fit into [archive], and returns them with the bytes each gave. The file being written to keeps
     * growing: a second pass, when one was left out, reads each file only as far as the first did, so it gives the same bytes.
     */
    private fun zip(logFiles: List<File>, archive: File, maxBytes: Long): List<Pair<File, Long>> {
        val fitted = mutableListOf<Pair<File, Long>>()
        var overflowed = false
        CountingOutputStream(archive.outputStream().buffered()).use { counting ->
            ZipOutputStream(counting).use { zip ->
                val readable = logFiles.asSequence().mapNotNull { file -> openOrNull(file)?.let { file to it } }
                for ((file, stream) in readable) {
                    val length = stream.use { zip.putEntry(file.name, it, Long.MAX_VALUE) }
                    val fits = counting.count + centralDirectoryBytes(fitted + (file to length)) <= maxBytes
                    // The newest file alone over the cap stays, and nothing older goes with it
                    if (fits || fitted.isEmpty()) fitted += file to length
                    if (!fits) {
                        overflowed = fitted.last().first != file
                        break
                    }
                }
            }
        }
        if (overflowed) {
            Timber.i("The log report leaves out the oldest log files to fit $maxBytes bytes")
            ZipOutputStream(archive.outputStream().buffered()).use { zip ->
                for ((file, length) in fitted) {
                    val stream = openOrNull(file) ?: throw IOException("A log file went while it was archived")
                    stream.use { zip.putEntry(file.name, it, length) }
                }
            }
        }
        return fitted
    }

    private fun openOrNull(file: File): InputStream? = try {
        FileInputStream(file)
    } catch (e: IOException) {
        Timber.w("A log file couldn't be read for the report: ${e.javaClass.simpleName}")
        null
    }

    /** Writes at most [limit] bytes of [input] as the entry [name], and returns how many it wrote. */
    private fun ZipOutputStream.putEntry(name: String, input: InputStream, limit: Long): Long {
        putNextEntry(ZipEntry(name))
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var written = 0L
        while (written < limit) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - written).toInt())
            if (read < 0) break
            write(buffer, 0, read)
            written += read
        }
        closeEntry()
        return written
    }

    private fun centralDirectoryBytes(entries: List<Pair<File, Long>>): Long =
        END_RECORD_BYTES + entries.sumOf { (file, _) -> CENTRAL_HEADER_BYTES + file.name.toByteArray().size.toLong() }

    private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        var count = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            count += len
        }
    }
}
