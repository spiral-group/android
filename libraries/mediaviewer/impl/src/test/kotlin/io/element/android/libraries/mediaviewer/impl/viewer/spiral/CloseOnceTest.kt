/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CloseOnceTest {
    @Test
    fun `the close button, a drag, Back and a removal close the viewer once between them`() {
        var closes = 0
        val closeOnce = CloseOnce { beforeLeaving ->
            beforeLeaving()
            closes++
        }
        assertThat(closeOnce.isClosing).isFalse()

        val results = listOf("close button", "drag", "back", "removed").map { closeOnce.close() }

        assertThat(closes).isEqualTo(1)
        assertThat(results).containsExactly(true, false, false, false).inOrder()
        assertThat(closeOnce.isClosing).isTrue()
    }

    @Test
    fun `only the call that closes runs its errand, so Reply after close or twice asks nothing more`() {
        val errands = mutableListOf<String>()
        val closeOnce = CloseOnce { beforeLeaving -> beforeLeaving() }
        closeOnce.close { errands += "reply 1" }
        closeOnce.close { errands += "reply 2" }
        assertThat(errands).containsExactly("reply 1")

        val afterClose = CloseOnce { beforeLeaving -> beforeLeaving() }
        afterClose.close()
        afterClose.close { errands += "reply after close" }
        assertThat(errands).containsExactly("reply 1")
    }
}
