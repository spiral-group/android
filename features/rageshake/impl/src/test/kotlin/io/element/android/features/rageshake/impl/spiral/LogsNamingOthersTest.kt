/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.rageshake.impl.spiral

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LogsNamingOthersTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val cache by lazy { folder.newFolder("cache") }
    private val kept by lazy { folder.newFolder("no_backup") }
    private val logs get() = File(cache, "logs2")

    /** One start of the app: before the SDK writes, and the deletion after. */
    private fun start(isKilledBeforeDeleting: Boolean = false) {
        val sut = LogsNamingOthers(cache, kept)
        sut.setAside()
        if (!isKilledBeforeDeleting) sut.delete()
    }

    private fun log(path: String) = File(logs, path).apply {
        parentFile!!.mkdirs()
        writeText("a line")
    }

    @Test
    fun `the files from before go from every folder, and the ones written since stay at the next starts`() {
        val before = listOf("logs.2026-12-22-10.log", "local-only/logs.2026-12-22-11.log", "rageshakes.example.org/logs.2026-12-22-12.log", "logcat.log")
        before.forEach(::log)
        start()
        assertThat(cache.walk().filter { it.isFile }.toList()).isEmpty()
        val since = listOf("logs.2026-12-23-10.log", "local-only/logs.2026-12-23-11.log").map(::log)
        repeat(2) { start() }
        assertThat(cache.walk().filter { it.isFile }.toList()).containsExactlyElementsIn(since)
    }

    @Test
    fun `nothing that reads the logs finds them any more, before they are deleted`() {
        log("logs.2026-12-22-10.log")
        start(isKilledBeforeDeleting = true)
        assertThat(logs.exists()).isFalse()
        // The next start deletes them, and leaves what was written since
        val since = log("logs.2026-12-23-10.log")
        start()
        assertThat(cache.walk().filter { it.isFile }.toList()).containsExactly(since)
    }

    @Test
    fun `files that couldn't be deleted are tried again at the next start`() {
        log("local-only/logs.2026-12-22-10.log")
        // A folder that can't be written to keeps its files
        File(logs, "local-only").setWritable(false)
        start()
        assertThat(logs.exists()).isFalse()
        val left = File(cache, "${LogsNamingOthers.SET_ASIDE_DIRECTORY_NAME}/local-only")
        assertThat(left.list()).hasLength(1)
        left.setWritable(true)
        val since = log("local-only/logs.2026-12-23-10.log")
        start()
        assertThat(cache.walk().filter { it.isFile }.toList()).containsExactly(since)
    }

    /** A folder can't be moved nor taken away in a cache that can't be written to; its files can. */
    @Test
    fun `where the folder can't be moved its files are deleted in place, once`() {
        log("logs.2026-12-22-10.log")
        log("local-only/logs.2026-12-22-11.log")
        cache.setWritable(false)
        try {
            LogsNamingOthers(cache, kept).setAside()
            assertThat(cache.walk().filter { it.isFile }.toList()).isEmpty()
            val since = log("logs.2026-12-23-10.log")
            start()
            assertThat(since.exists()).isTrue()
        } finally {
            cache.setWritable(true)
        }
    }

    @Test
    fun `a start that ended before it could say so doesn't cost the logs written since`() {
        log("logs.2026-12-22-10.log")
        start(isKilledBeforeDeleting = true)
        File(kept, LogsNamingOthers.DONE_FILE_NAME).delete()
        val since = log("logs.2026-12-23-10.log")
        start()
        assertThat(cache.walk().filter { it.isFile }.toList()).containsExactly(since)
    }

    @Test
    fun `an app just installed keeps its first logs`() {
        start()
        val first = log("logs.2026-12-23-10.log")
        start()
        assertThat(first.exists()).isTrue()
    }
}
