/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral.posts

import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostTouches

/**
 * A [SpiralPostTouches] that answers what a test says and records what it was told, with the time in seconds. The rules themselves are
 * the crate's, run on a device by post-touches-vectors.json.
 */
class FakeSpiralPostTouches(
    var isRecentResult: (Double) -> Boolean = { false },
    var consumeForExpandResult: (Double) -> Boolean = { false },
    var allowsHapticResult: (Double) -> Boolean = { true },
) : SpiralPostTouches {
    /** Every call, in order: its name and its time, none for [revoke]. */
    val calls: MutableList<Pair<String, Double?>> = java.util.Collections.synchronizedList(mutableListOf())

    override fun record(atSeconds: Double) {
        calls += "record" to atSeconds
    }

    override fun revoke() {
        calls += "revoke" to null
    }

    override fun viewerClosed(atSeconds: Double) {
        calls += "viewerClosed" to atSeconds
    }

    override fun isRecent(atSeconds: Double): Boolean {
        calls += "isRecent" to atSeconds
        return isRecentResult(atSeconds)
    }

    override fun consumeForExpand(atSeconds: Double): Boolean {
        calls += "consumeForExpand" to atSeconds
        return consumeForExpandResult(atSeconds)
    }

    override fun allowsHaptic(atSeconds: Double): Boolean {
        calls += "allowsHaptic" to atSeconds
        return allowsHapticResult(atSeconds)
    }
}
