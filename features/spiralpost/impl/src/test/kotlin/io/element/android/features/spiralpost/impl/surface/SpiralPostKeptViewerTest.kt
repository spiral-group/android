/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * The one picture a screen's viewer leaves for the screen made anew: memory only, taken once, for that post alone, and not for long. And
 * which post's viewer was open, kept in the activity's saved state for a process started again (its room's screen is made anew then).
 */
class SpiralPostKeptViewerTest {
    private val me = SessionId("@me:spiral.test")
    private val post = EventId("\$post")
    private val roomA = RoomId("!a:spiral.test")
    private val roomB = RoomId("!b:spiral.test")

    @Test
    fun `the picture kept for a post's viewer is taken once`() = runTest {
        val kept = SpiralPostKeptViewer(backgroundScope)
        kept.keep(me, post, "picture")
        assertThat(kept.take(me, post)).isEqualTo("picture")
        assertThat(kept.take(me, post)).isNull()
    }

    @Test
    fun `another post's or another account's ask gets nothing, and the picture goes all the same`() = runTest {
        val kept = SpiralPostKeptViewer(backgroundScope)
        kept.keep(me, post, "picture")
        assertThat(kept.take(me, EventId("\$other"))).isNull()
        assertThat(kept.take(me, post)).isNull()
        kept.keep(me, post, "picture")
        assertThat(kept.take(SessionId("@other:spiral.test"), post)).isNull()
        assertThat(kept.take(me, post)).isNull()
    }

    @Test
    fun `a picture nobody asks for goes after a while, and a newer one replaces it`() = runTest {
        val kept = SpiralPostKeptViewer(backgroundScope)
        kept.keep(me, post, "old")
        kept.keep(me, post, "new")
        assertThat(kept.take(me, post)).isEqualTo("new")
        kept.keep(me, post, "picture")
        advanceTimeBy(SpiralPostKeptViewer.KEEP_MILLIS + 1)
        runCurrent()
        assertThat(kept.take(me, post)).isNull()
    }

    @Test
    fun `the viewer open is what the activity keeps, and a process started again takes it back once, in its own room only`() = runTest {
        val kept = SpiralPostKeptViewer(backgroundScope)
        val timeline = Any()
        assertThat(kept.savedState()).isNull()
        kept.report(timeline, me, roomA, post)
        val saved = kept.savedState()
        assertThat(saved).isNotNull()

        val again = SpiralPostKeptViewer(backgroundScope)
        again.restore(saved, isPersonsRestart = true)
        assertThat(again.takeRestored(SessionId("@other:spiral.test"), roomA)).isNull()
        assertThat(again.takeRestored(me, roomA)).isNull()
        again.restore(saved, isPersonsRestart = true)
        assertThat(again.takeRestored(me, roomB)).isNull()
        assertThat(again.takeRestored(me, roomA)).isNull()
        again.restore(saved, isPersonsRestart = true)
        assertThat(again.takeRestored(me, roomA)).isEqualTo(post)
        assertThat(again.takeRestored(me, roomA)).isNull()
    }

    @Test
    fun `a closed viewer is kept by nobody, and another screen's close leaves the open one kept`() = runTest {
        val kept = SpiralPostKeptViewer(backgroundScope)
        val room = Any()
        val thread = Any()
        kept.report(room, me, roomA, post)
        kept.report(thread, me, roomA, null)
        assertThat(kept.savedState()).isNotNull()
        kept.report(room, me, roomA, null)
        assertThat(kept.savedState()).isNull()
    }

    @Test
    fun `the same process made anew has the screen's own saved state, and one taken back late is for nobody`() = runTest {
        val kept = SpiralPostKeptViewer(backgroundScope)
        kept.report(Any(), me, roomA, post)
        val saved = kept.savedState()

        val recreated = SpiralPostKeptViewer(backgroundScope)
        recreated.restore(saved, isPersonsRestart = false)
        assertThat(recreated.takeRestored(me, roomA)).isNull()

        val late = SpiralPostKeptViewer(backgroundScope)
        late.restore(saved, isPersonsRestart = true)
        advanceTimeBy(SpiralPostKeptViewer.RESTORED_MILLIS + 1)
        runCurrent()
        assertThat(late.takeRestored(me, roomA)).isNull()
        late.restore("not a kept viewer", isPersonsRestart = true)
        assertThat(late.takeRestored(me, roomA)).isNull()
    }

    @Test
    fun `a viewer left longer ago than a few minutes opens nothing when its process starts again`() = runTest {
        var now = 1_000_000L
        val kept = SpiralPostKeptViewer(backgroundScope).apply { wallClock = { now } }
        kept.report(Any(), me, roomA, post)
        val saved = kept.savedState()

        now += SpiralPostKeptViewer.SAVED_MAX_AGE_MILLIS - 1
        val soon = SpiralPostKeptViewer(backgroundScope).apply { wallClock = { now } }
        soon.restore(saved, isPersonsRestart = true)
        assertThat(soon.takeRestored(me, roomA)).isEqualTo(post)

        now += 2
        val days = SpiralPostKeptViewer(backgroundScope).apply { wallClock = { now } }
        days.restore(saved, isPersonsRestart = true)
        assertThat(days.takeRestored(me, roomA)).isNull()
        // A clock set back is no age to trust
        val back = SpiralPostKeptViewer(backgroundScope).apply { wallClock = { 0L } }
        back.restore(saved, isPersonsRestart = true)
        assertThat(back.takeRestored(me, roomA)).isNull()
    }
}
