/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.verification

/** Why verifying another person failed (the SDK's `SpiralVerificationError`). */
enum class SpiralVerificationFailure {
    /**
     * A device of the person's own isn't confirmed by their identity, so nothing encrypted goes out, the verification included. Not a word
     * about the other person: the way out is to confirm that device or sign it out, and then to ask again.
     */
    OwnDevicesUnconfirmed,

    /** Anything else. */
    Other,
}
