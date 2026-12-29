/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.posts

/**
 * Whether a post, or a draft, runs here, as Rust answers from the event's own fact and the room's encryption
 * (`spiral_post_opening`, rings-and-clear-posts-1.0.5 § B1). The app adds no rule of its own on top.
 */
enum class SpiralPostOpening {
    /** It runs. */
    Opens,

    /** It came in the clear and the room's encryption isn't known yet: it waits, neither run nor refused. */
    RoomNotKnown,

    /** It came in the clear into an encrypted room: «Unencrypted post not opened.», and nothing runs. */
    SentInClear,
}
