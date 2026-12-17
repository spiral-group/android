/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import androidx.lifecycle.Lifecycle
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.FakeLifecycleOwner
import org.junit.Test

class FeedOnScreenTest {
    @Test
    fun `a feed page counts while it is started, and a chat over it ends that`() {
        val onScreen = FeedOnScreen()
        val page = FakeLifecycleOwner(Lifecycle.State.CREATED)
        page.lifecycle.addObserver(onScreen.observer())
        assertThat(onScreen.isShown).isFalse()
        page.givenState(Lifecycle.State.RESUMED)
        assertThat(onScreen.isShown).isTrue()
        // A chat pushed over the page stops it
        page.givenState(Lifecycle.State.CREATED)
        assertThat(onScreen.isShown).isFalse()
    }

    @Test
    fun `Latest and a page count apart, and closing twice counts once`() {
        val onScreen = FeedOnScreen()
        val latest = onScreen.show()
        val page = onScreen.show()
        latest.close()
        latest.close()
        assertThat(onScreen.isShown).isTrue()
        page.close()
        assertThat(onScreen.isShown).isFalse()
    }
}
