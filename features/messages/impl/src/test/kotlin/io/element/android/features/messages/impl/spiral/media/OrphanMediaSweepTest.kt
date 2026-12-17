/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.media

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.io.path.createTempDirectory
import kotlin.time.Duration.Companion.hours

/** What a process death leaves in the shared folders goes at the next session's start, once it is a day old. */
class OrphanMediaSweepTest {
    @Test
    fun `files over a day old go, fresh ones stay`() {
        val now = 1_800_000_000_000L
        val uploads = createTempDirectory("uploads").toFile()
        val edited = createTempDirectory("edited-media").toFile()
        val old = listOf(uploads.resolve("old.jpg"), edited.resolve("old-edited.jpg"))
        val fresh = listOf(uploads.resolve("fresh.jpg"), edited.resolve("fresh-edited.jpg"), uploads.resolve("almost-a-day.jpg"))
        (old + fresh).forEach { it.writeText(it.name) }
        old.forEach { it.setLastModified(now - 25.hours.inWholeMilliseconds) }
        fresh.forEach { it.setLastModified(now - 1.hours.inWholeMilliseconds) }
        fresh.last().setLastModified(now - 23.hours.inWholeMilliseconds)

        val removed = OrphanMediaSweep.sweep(listOf(uploads, edited, uploads.resolve("missing")), now)

        assertThat(removed).isEqualTo(2)
        assertThat(old.none { it.exists() }).isTrue()
        assertThat(fresh.all { it.exists() }).isTrue()
    }
}
