/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.SpiralNotificationCleaner
import io.element.android.libraries.spiralpush.api.SpiralOnScreen
import io.element.android.libraries.spiralpush.api.SpiralScreenObserver
import io.element.android.libraries.spiralpush.api.SpiralTarget
import org.junit.Test

class SpiralScreenObserverTest {
    private val alice = SessionId("@alice:spiral.md")

    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this)
    }

    @Test
    fun `a resumed screen is what is shown and clears its notifications, a paused one is no longer shown`() {
        val onScreen = DefaultSpiralOnScreen()
        val cleared = mutableListOf<SpiralTarget>()
        val cleaner = object : SpiralNotificationCleaner {
            override fun clear(sessionId: SessionId, target: SpiralTarget) {
                cleared += target
            }

            override fun clearAll(sessionId: SessionId) = Unit
        }
        val card = Owner().apply { lifecycle.addObserver(SpiralScreenObserver(onScreen, cleaner, alice, SpiralTarget.Approval("a1"))) }
        val post = Owner().apply { lifecycle.addObserver(SpiralScreenObserver(onScreen, cleaner, alice, SpiralTarget.Post("p1"))) }

        card.lifecycle.currentState = Lifecycle.State.RESUMED
        assertThat(onScreen.shown.value).isEqualTo(SpiralOnScreen.Shown(alice, SpiralTarget.Approval("a1")))
        assertThat(cleared).containsExactly(SpiralTarget.Approval("a1"))

        // A post pushed over the card: the card pauses after the post said what it shows, which stays
        post.lifecycle.currentState = Lifecycle.State.RESUMED
        card.lifecycle.currentState = Lifecycle.State.STARTED
        assertThat(onScreen.shown.value).isEqualTo(SpiralOnScreen.Shown(alice, SpiralTarget.Post("p1")))

        post.lifecycle.currentState = Lifecycle.State.STARTED
        assertThat(onScreen.shown.value).isNull()
    }
}
