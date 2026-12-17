/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.media

/**
 * @property mxcUri where the ciphertext is.
 * @property fileJson the `EncryptedFile` object for a message's `file`. It holds the key, so it is never logged.
 */
data class SpiralEncryptedUpload(
    val mxcUri: String,
    val fileJson: String,
) {
    override fun toString(): String = "SpiralEncryptedUpload(mxcUri=$mxcUri, fileJson=<redacted>)"
}
