/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostTouches

/**
 * The reader's touches on one app instance (W9 § 3.2, § 3.5; iOS `SpiralAppActivation`): the host's word, never the frame's. One per
 * instance, so a pooled view's last touch never counts for the next post. The surface records touches on this phone's clock; every rule
 * (the 5 s window, one expand per touch, the viewer's close, the haptics bucket) is the crate's ([SpiralPostTouches], P6).
 *
 * @param nowMillis a monotonic clock in milliseconds, handed to the crate in seconds.
 * @param touches this instance's own (`SpiralAppPosts.newPostTouches`).
 */
class SpiralPostActivation(
    private val nowMillis: () -> Long,
    private val touches: SpiralPostTouches,
) {
    private val nowSeconds get() = nowMillis() / 1000.0

    fun recordTouch() = touches.record(nowSeconds)

    /** A touch that turned out to scroll the list, not the post. */
    fun revokeTouch() = touches.revoke()

    /** The viewer closed: the next `ui.expand` needs a touch newer than this. */
    fun viewerClosed() = touches.viewerClosed(nowSeconds)

    /** Whether the reader touched the post in the last 5 s: a write made now is `touched` (SDK spiral.28, `SpiralPostTouches.isRecent`). */
    fun isRecent(): Boolean = touches.isRecent(nowSeconds)

    /** Takes the screen once for a recent touch newer than the last expand or viewer close; the next expand needs a new touch. */
    fun consumeForExpand(): Boolean = touches.consumeForExpand(nowSeconds)

    /** `ui.haptic`, within its bucket. Feel, not data: not behind a touch. */
    fun allowsHaptic(): Boolean = touches.allowsHaptic(nowSeconds)
}
