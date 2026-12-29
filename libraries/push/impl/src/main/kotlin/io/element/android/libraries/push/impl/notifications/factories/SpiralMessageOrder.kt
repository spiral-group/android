/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.notifications.factories

import android.app.Notification
import androidx.core.app.NotificationCompat.MessagingStyle
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.push.impl.notifications.factories.DefaultNotificationCreator.Companion.MESSAGE_EVENT_ID
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent

// FCM's re-delivery after a force-stop, or a phone coming back online, can hand a room's messages over out of order and in
// several batches (RELEASE-1.0.5, staging day D5). Element adds each batch after the lines a notification already shows; these
// keep the room's notification in time order across batches.

/**
 * A line of our own (a quick reply, or the line saying it failed) is written now, from what the notification shows, and
 * carries the phone's clock. It is never placed before the newest line shown, so a clock that is behind can't hide it among
 * older messages once the lines are sorted.
 */
internal fun MessagingStyle.spiralOwnLinesAfterShown(events: List<NotifiableMessageEvent>): List<NotifiableMessageEvent> {
    val newestShown = (messages.map { it.timestamp } + events.filterNot { it.outGoingMessage }.map { it.timestamp }).maxOrNull()
        ?: return events
    return events.map { if (it.outGoingMessage && it.timestamp < newestShown) it.copy(timestamp = newestShown) else it }
}

/** The lines in time order; the sort is stable, so an image keeps its caption after it and equal times keep their order. */
internal fun MessagingStyle.spiralSortByTime() {
    messages.sortBy { it.timestamp }
}

/**
 * The newest message someone else sent among the lines, the one a thread's quick reply answers. Our own lines are left out:
 * a quick reply's line carries a made-up event id.
 */
internal fun MessagingStyle.spiralNewestIncomingEventId(): EventId? =
    messages.asReversed().firstNotNullOfOrNull { message -> message.extras.getString(MESSAGE_EVENT_ID)?.takeIf { message.person != null } }?.let(::EventId)

/** The notification, when it already shows a message newer than this batch's newest: then its time and ticker stay. */
internal fun Notification?.spiralIfNewerThan(timestamp: Long): Notification? = this?.takeIf { it.`when` > timestamp }
