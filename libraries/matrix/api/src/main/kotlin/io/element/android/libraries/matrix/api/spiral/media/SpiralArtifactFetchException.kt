/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.media

/**
 * Why a post's artifact couldn't be read ([io.element.android.libraries.matrix.api.spiral.SpiralClient.fetchPostArtifact]). The SDK's own
 * text stays out: none of it is for a screen.
 */
sealed class SpiralArtifactFetchException : Exception() {
    /** Larger than any reader opens: [atLeast] bytes is only a lower bound, the read stopped there. */
    class TooLarge(val atLeast: Long) : SpiralArtifactFetchException()

    /** The server has no such media. */
    class NotFound : SpiralArtifactFetchException()

    /** Its key or hash doesn't match what the post says. */
    class Undecryptable : SpiralArtifactFetchException()

    /** The network, the server or the bound of the read: worth another try later. */
    class Unavailable : SpiralArtifactFetchException()
}
