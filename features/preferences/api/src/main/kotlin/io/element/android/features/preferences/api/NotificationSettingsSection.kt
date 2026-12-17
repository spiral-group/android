/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.api

import androidx.compose.runtime.Composable

/**
 * A part of the notification settings that another feature brings (W10 § 8.4): the feed's section (A21). Contributed into a set of
 * the session; none is drawn until its feature contributes it. The UnifiedPush notice is the screen's own (A13 § 10).
 */
interface NotificationSettingsSection {
    val place: Place

    /** Draws the section; its own state is its feature's, read as long as it is on screen. */
    @Composable
    fun Content()

    enum class Place {
        /** After Element's message sections, before the sounds: the feed's likes, comments and replies. */
        AfterMessages,
    }
}
