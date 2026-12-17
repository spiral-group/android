/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralpost.api.SpiralPostTimeline
import org.junit.Test

/**
 * I7 row 13: the page's one post follows the page (I7 § 1.4, «The live card»). Covered, a timeline stops every app it runs and drains its
 * pool (`SpiralPostTimeline.setCovered`); closed, it is gone. The registry's own log on the emulator is the row's other half.
 */
class CatalogLiveCardTest {
    private val timeline = FakeSpiralPostTimeline()
    private val card = CatalogLiveCard(SpiralPostTimeline.Factory { timeline })
    private val owner = object : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun `the page's post plays in a timeline of its own`() {
        assertThat(card.timeline).isSameInstanceAs(timeline)
    }

    // Measured on the emulator: a room's timeline keeps a page's app running after a swipe (2 live); the catalogue runs one at a time
    @Test
    fun `the page's timeline runs one post at a time, not as many as a room keeps`() {
        val asked = mutableListOf<SpiralPostTimeline.Cap>()
        CatalogLiveCard { cap -> timeline.also { asked += cap } }

        assertThat(asked).containsExactly(SpiralPostTimeline.Cap.One)
    }

    @Test
    fun `backgrounding the app stops the post, and coming back starts it again on the same page`() {
        owner.registry.addObserver(card)
        owner.registry.currentState = Lifecycle.State.RESUMED
        val before = timeline.covered.toList()

        owner.registry.currentState = Lifecycle.State.CREATED
        assertWithMessage("paused, then stopped: the post stops").that(timeline.covered.drop(before.size).lastOrNull()).isTrue()

        owner.registry.currentState = Lifecycle.State.RESUMED
        assertWithMessage("in front again: it starts again").that(timeline.covered.lastOrNull()).isFalse()
        assertThat(timeline.closed).isEqualTo(0)
    }

    @Test
    fun `leaving the page, Back included, closes its post`() {
        owner.registry.addObserver(card)
        owner.registry.currentState = Lifecycle.State.RESUMED

        owner.registry.currentState = Lifecycle.State.DESTROYED

        assertThat(timeline.closed).isEqualTo(1)
    }
}
