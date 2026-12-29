/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertThat
import com.lemonappdev.konsist.api.Konsist
import org.junit.Test

/**
 * A call's decline, a poll's vote and a poll's end go out directly (1.0.5, RELEASE-1.0.5 «not sent with the reason»): Element's queued
 * sends of them, refused by encryption, stayed at the head of the room's send queue unseen and held every later message of the room.
 * The decline has one path, the ring's (`CallDeclines` → `SpiralRoom.declineCall`); the timeline's poll sends call the SDK's direct ones.
 */
class KonsistSpiralDirectSendsTest {
    @Test
    fun `nothing calls Element's queued decline, vote or poll end`() {
        val queued = Regex("""\b(innerRoom|inner)\.(declineCall|sendPollResponse|endPoll)\(""")
        val callers = Konsist.scopeFromProduction().files
            .filter { queued.containsMatchIn(it.text) }
            .map { it.path }
        assertThat(callers).isEmpty()
    }

    @Test
    fun `the app declines a call only through the ring's direct decline`() {
        // `BaseRoom.declineCall` is Element's, through the send queue; Spiral's is `room.spiral.declineCall`
        val elementDecline = Regex("""(?<!spiral)\.declineCall\(""")
        val callers = Konsist.scopeFromProduction().files
            .filter { !it.path.contains("/libraries/matrix/") }
            .filter { elementDecline.containsMatchIn(it.text) }
            .map { it.path }
        assertThat(callers).isEmpty()
    }
}
