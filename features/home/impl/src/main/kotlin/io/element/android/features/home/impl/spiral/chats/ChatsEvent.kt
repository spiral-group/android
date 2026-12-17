/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

sealed interface ChatsEvent {
    /** The rows on the screen, by their place among the rows. */
    data class VisibleRowsChanged(val range: IntRange) : ChatsEvent

    /** The list isn't on the screen any more. */
    data object ListHidden : ChatsEvent

    /** A button of a banner that only asks the system for something. The ones of the recovery's banners lead to other screens. */
    data class BannerPrimaryClick(val banner: ChatsBanner) : ChatsEvent

    data class DismissBanner(val banner: ChatsBanner) : ChatsEvent
}
