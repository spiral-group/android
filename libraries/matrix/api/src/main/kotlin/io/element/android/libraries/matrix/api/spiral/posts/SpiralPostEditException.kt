/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.posts

/** Why no edit of a post was built (`Room.spiral_post_edit_content`, spiral.29): [refusal], the SDK's `SpiralPostEditRefusal`. */
class SpiralPostEditException(val refusal: SpiralPostEditRefusal) : Exception("The post's edit was refused: $refusal")

/** The SDK's `SpiralPostEditRefusal` one for one. */
enum class SpiralPostEditRefusal {
    /** The event to replace is not named by a Matrix event ID. */
    InvalidEventId,

    /** The post and its file, or the event read, are no post. */
    NotAPost,

    /** The post's content or the edit is past `spiralPostContentMaxBytes()`: it wouldn't fit a homeserver's event once encrypted. */
    TooLarge,

    /** The server has no such event in the room. */
    NotFound,

    /** The event couldn't be read or decrypted now: try again, never an answer about the post. */
    ReadFailed,

    /** Someone else sent the event. */
    NotAuthor,

    /** The event was deleted. */
    Redacted,

    /** The event is no message. */
    NotEditable,
}
