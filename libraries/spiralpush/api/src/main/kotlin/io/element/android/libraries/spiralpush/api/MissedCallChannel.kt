/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.api

/**
 * The channel Element posts a missed call on: Messages, which is heads-up with its sound (AD35, W1 § 4). Spiral's call notices that
 * the person must see in the background, such as a ring refused there (D9), go to the same channel.
 */
fun interface MissedCallChannel {
    fun id(): String
}
