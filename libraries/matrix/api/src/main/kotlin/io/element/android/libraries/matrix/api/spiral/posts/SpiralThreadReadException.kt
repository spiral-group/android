/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.posts

/**
 * Why a generation thread's newest live-post marker wasn't read (the SDK's `SpiralThreadReadError`). None of them is an answer: a failed
 * read is never «no live post». Every kind is met the same way (agreed with iOS, 2026-12-08): «Couldn't check», with Retry and «Publish as
 * new», never «Send», and Retry is never the only way out, as some of them don't pass.
 */
sealed class SpiralThreadReadException(message: String) : Exception(message) {
    /** The server didn't answer, or answered with an error; it may stay so (a room the person left). */
    class Unavailable : SpiralThreadReadException("The thread couldn't be read from the server")

    /** One of the person's own events, newer than any marker read, couldn't be decrypted here: it may be the newest marker. */
    class Undecryptable : SpiralThreadReadException("One of the person's own events in the thread couldn't be decrypted")

    /** The server's read ended without the draft the person tapped. */
    class Incomplete : SpiralThreadReadException("The thread's read didn't hold its draft")

    /** The read took more than its pages or its time. */
    class TooLong : SpiralThreadReadException("The thread's read took too long")
}
