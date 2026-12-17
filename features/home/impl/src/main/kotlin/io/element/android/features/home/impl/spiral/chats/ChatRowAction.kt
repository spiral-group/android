/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.annotation.StringRes
import io.element.android.features.home.impl.R
import io.element.android.libraries.ui.strings.CommonStrings

/** What the sheet of a row offers, which a screen reader has on the row too. */
internal enum class ChatRowAction(@StringRes val label: Int) {
    MarkAsRead(CommonStrings.action_mark_as_read),
    MarkAsUnread(R.string.screen_roomlist_mark_as_unread),
    AddFavourite(CommonStrings.common_favourite),
    RemoveFavourite(CommonStrings.common_favourited),
    Settings(CommonStrings.common_settings),
    Report(CommonStrings.action_report_room),
    Leave(CommonStrings.action_leave_room),
}

/** In the order of the sheet. */
internal fun ChatRowState.actions(canReportRoom: Boolean): List<ChatRowAction> = listOfNotNull(
    if (unread == ChatRowUnread.None) ChatRowAction.MarkAsUnread else ChatRowAction.MarkAsRead,
    if (summary.isFavorite) ChatRowAction.RemoveFavourite else ChatRowAction.AddFavourite,
    ChatRowAction.Settings,
    ChatRowAction.Report.takeIf { canReportRoom },
    ChatRowAction.Leave.takeIf { offersLeave },
)
