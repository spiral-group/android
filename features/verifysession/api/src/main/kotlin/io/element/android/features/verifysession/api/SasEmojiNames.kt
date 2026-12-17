/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.verifysession.api

import androidx.annotation.StringRes

/**
 * The app's own name, in the app's language, of an emoji of Matrix's SAS table by its place in it (0–63). For a screen outside this
 * feature that shows the seven emojis, as the Agents tab's verification does (W5 § 6); the names stay where Element keeps them.
 */
fun interface SasEmojiNames {
    @StringRes
    fun nameOf(index: Int): Int
}
