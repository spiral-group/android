/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.report

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipFile
import kotlin.random.Random

class SpiralLogArchiveTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val date = LocalDate.of(2026, 12, 19)

    @Test
    fun `the log files are the rotating ones, newest first, without a saved logcat`() {
        val logs = temporaryFolder.newFolder("logs")
        val old = logFile(logs, "logs.2026-12-18-10.log", modified = 1_000)
        val newest = logFile(logs, "logs.2026-12-19-07.log", modified = 3_000)
        val middle = logFile(logs, "logs.2026-12-19-06.log", modified = 2_000)
        logFile(logs, "logcat.log", modified = 4_000)
        File(logs, "notes.txt").writeText("not a log")
        File(logs, "old-domain").mkdirs()

        assertThat(SpiralLogArchive.logFiles(logs)).containsExactly(newest, middle, old).inOrder()
    }

    @Test
    fun `a missing log directory has no log files`() {
        assertThat(SpiralLogArchive.logFiles(File(temporaryFolder.root, "none"))).isEmpty()
    }

    @Test
    fun `every file goes in when they fit, newest first`() {
        val logs = temporaryFolder.newFolder("logs")
        val files = (1..3).map { logFile(logs, "logs.$it.log", size = 300) }.reversed()

        val archive = SpiralLogArchive.make(files, temporaryFolder.root, maxBytes = 10_000, date = date)

        assertThat(archive.name).isEqualTo("Spiral-logs-2026-12-19.zip")
        assertThat(archive.parentFile!!.name).startsWith(SpiralLogArchive.WORK_DIRECTORY_PREFIX)
        assertThat(entries(archive)).containsExactly("logs.3.log", "logs.2.log", "logs.1.log").inOrder()
        assertThat(ZipFile(archive).use { zip -> zip.getInputStream(zip.getEntry("logs.2.log")).readBytes() }).isEqualTo(files[1].readBytes())
    }

    @Test
    fun `over the cap, the oldest files are left out first`() {
        val logs = temporaryFolder.newFolder("logs")
        // Random bytes don't compress: each entry takes about its size plus the zip's headers
        val files = (1..5).map { logFile(logs, "logs.$it.log", size = 300) }.reversed()

        val archive = SpiralLogArchive.make(files, temporaryFolder.root, maxBytes = 1_000, date = date)

        assertThat(archive.length()).isAtMost(1_000)
        assertThat(entries(archive)).containsExactly("logs.5.log", "logs.4.log").inOrder()
    }

    @Test
    fun `the newest file always stays, even alone over the cap`() {
        val logs = temporaryFolder.newFolder("logs")
        val files = listOf(logFile(logs, "logs.2.log", size = 3_000), logFile(logs, "logs.1.log", size = 300))

        val archive = SpiralLogArchive.make(files, temporaryFolder.root, maxBytes = 1_000, date = date)

        assertThat(entries(archive)).containsExactly("logs.2.log")
    }

    @Test
    fun `a file rotated away meanwhile is left out`() {
        val logs = temporaryFolder.newFolder("logs")
        val gone = File(logs, "logs.2.log")
        val kept = logFile(logs, "logs.1.log", size = 100)

        val archive = SpiralLogArchive.make(listOf(gone, kept), temporaryFolder.root, maxBytes = 10_000, date = date)

        assertThat(entries(archive)).containsExactly("logs.1.log")
    }

    @Test
    fun `no log file is no archive, and nothing is left behind`() {
        val parent = temporaryFolder.newFolder("cache")

        assertThrows(SpiralLogArchive.NoLogFilesException::class.java) {
            SpiralLogArchive.make(listOf(File(parent, "gone.log")), parent, date = date)
        }
        assertThat(parent.listFiles()).isEmpty()
    }

    @Test
    fun `earlier archives are swept before a new one, and nothing else is`() {
        val logs = temporaryFolder.newFolder("logs")
        val parent = temporaryFolder.newFolder("cache")
        val leftover = File(parent, "${SpiralLogArchive.WORK_DIRECTORY_PREFIX}old").apply { mkdirs() }
        File(leftover, "Spiral-logs-2026-12-18.zip").writeText("old")
        val other = File(parent, "temp").apply { mkdirs() }
        val logsInCache = File(parent, "logs.log").apply { writeText("x") }

        val archive = SpiralLogArchive.make(listOf(logFile(logs, "logs.1.log", size = 10)), parent, date = date)

        assertThat(leftover.exists()).isFalse()
        assertThat(other.exists()).isTrue()
        assertThat(logsInCache.exists()).isTrue()
        assertThat(archive.exists()).isTrue()
    }

    @Test
    fun `remove takes the archive's own folder`() {
        val logs = temporaryFolder.newFolder("logs")
        val archive = SpiralLogArchive.make(listOf(logFile(logs, "logs.1.log", size = 10)), temporaryFolder.root, date = date)

        SpiralLogArchive.removeAll(temporaryFolder.root)

        assertThat(archive.parentFile!!.exists()).isFalse()
        assertThat(logs.exists()).isTrue()
    }

    @Test
    fun `the zip's directory counts toward the cap`() {
        val logs = temporaryFolder.newFolder("logs")
        val files = listOf(logFile(logs, "logs.2.log", size = 400), logFile(logs, "logs.1.log", size = 400))
        val whole = SpiralLogArchive.make(files, temporaryFolder.newFolder(), maxBytes = Long.MAX_VALUE, date = date).length()
        // One byte under the whole: without its central directory (an end record and a header per entry, over 100 bytes here) the
        // two files would still fit
        val archive = SpiralLogArchive.make(files, temporaryFolder.newFolder(), maxBytes = whole - 1, date = date)

        assertThat(entries(archive)).containsExactly("logs.2.log")
        assertThat(archive.length()).isAtMost(whole - 1)
    }

    @Test
    fun `an archive made again to fit holds each file's own bytes`() {
        val logs = temporaryFolder.newFolder("logs")
        val files = (1..4).map { logFile(logs, "logs.$it.log", size = 300) }.reversed()

        val archive = SpiralLogArchive.make(files, temporaryFolder.root, maxBytes = 1_000, date = date)

        ZipFile(archive).use { zip ->
            val names = zip.entries().toList().map { it.name }
            assertThat(names).containsExactly("logs.4.log", "logs.3.log").inOrder()
            for (name in names) {
                assertThat(zip.getInputStream(zip.getEntry(name)).use { it.readBytes() }).isEqualTo(File(logs, name).readBytes())
            }
        }
    }

    @Test
    fun `a report older than a day goes, a newer one stays, and nothing else is touched`() {
        val parent = temporaryFolder.newFolder("reports")
        val now = 10L * 24 * 60 * 60 * 1000
        val old = File(parent, "${SpiralLogArchive.WORK_DIRECTORY_PREFIX}old").apply { mkdirs() }
        File(old, "Spiral-logs-2026-12-17.zip").writeText("old")
        old.setLastModified(now - 25L * 60 * 60 * 1000)
        val fresh = File(parent, "${SpiralLogArchive.WORK_DIRECTORY_PREFIX}fresh").apply { mkdirs() }
        fresh.setLastModified(now - 1L * 60 * 60 * 1000)
        val other = File(parent, "temp").apply { mkdirs() }
        other.setLastModified(now - 48L * 60 * 60 * 1000)

        SpiralLogArchive.removeOld(parent, now)

        assertThat(old.exists()).isFalse()
        assertThat(fresh.exists()).isTrue()
        assertThat(other.exists()).isTrue()
    }

    private fun logFile(directory: File, name: String, size: Int = 10, modified: Long? = null) = File(directory, name).apply {
        writeBytes(Random(name.hashCode()).nextBytes(size))
        modified?.let { setLastModified(it) }
    }

    private fun entries(archive: File) = ZipFile(archive).use { zip -> zip.entries().toList().map { it.name } }
}
