/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.posts

/** Why no content of a post was built (`spiral_post_content_json`, spiral.34): [refusal], the SDK's `SpiralPostContentRefusal`. */
class SpiralPostContentException(val refusal: SpiralPostContentRefusal) : Exception("The post's content was refused: $refusal")

/** The SDK's `SpiralPostContentRefusal` one for one. */
enum class SpiralPostContentRefusal {
    /** The content is past `spiralPostContentMaxBytes()`: it wouldn't fit a homeserver's event once encrypted. */
    TooLarge,

    /** The post and its file are not content every reader reads as a post. */
    NotAPost,
}
