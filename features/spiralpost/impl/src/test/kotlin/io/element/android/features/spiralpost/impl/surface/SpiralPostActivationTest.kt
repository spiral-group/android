/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralPostActivation
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostTouches
import org.junit.Test

/** The phone's clock reaches the crate's touch rules in seconds, for every one of them (P6). */
class SpiralPostActivationTest {
    @Test
    fun `every rule is asked at the phone's time in seconds, never in milliseconds`() {
        var now = 12_345L
        val touches = FakeSpiralPostTouches()
        val activation = SpiralPostActivation(nowMillis = { now }, touches = touches)
        activation.recordTouch()
        activation.isRecent()
        now = 61_500L
        activation.viewerClosed()
        activation.consumeForExpand()
        activation.allowsHaptic()
        activation.revokeTouch()
        assertThat(touches.calls).containsExactly(
            "record" to 12.345,
            "isRecent" to 12.345,
            "viewerClosed" to 61.5,
            "consumeForExpand" to 61.5,
            "allowsHaptic" to 61.5,
            "revoke" to null,
        ).inOrder()
    }
}
