/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api

import kotlinx.coroutines.flow.StateFlow

/**
 * Whether the feed answered on or off last time for this account, so that the notification settings know on their first frame whether
 * the feed's section is there (W12 § 6.11; iOS `AccountSettings.feedIsOn`, 1.0.4). It is kept with the account's data and goes with it
 * at sign-out.
 */
interface FeedAnswerStore {
    /** Whether the account's file has been read: false only for a moment as the session starts. */
    val isLoaded: StateFlow<Boolean>

    /**
     * `true` when the feed answered on last time, `false` when off. Without an answer kept, `true` when the feed had given a first page of
     * Latest here when the file was read. `null` until [isLoaded]. Never reads the disk.
     */
    fun isOn(): Boolean?

    /** The feed's answer of now, kept for the next first frame. After sign-out nothing is written back. */
    fun keep(isOn: Boolean)
}
