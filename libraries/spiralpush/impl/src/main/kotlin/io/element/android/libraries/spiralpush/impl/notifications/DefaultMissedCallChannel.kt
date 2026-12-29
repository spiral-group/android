/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.push.impl.notifications.channels.NotificationChannels
import io.element.android.libraries.spiralpush.api.MissedCallChannel

/** Upstream's own choice for a missed call (`NotificationCreator`: the incoming-call channel that doesn't ring), read, not repeated. */
@ContributesBinding(AppScope::class)
class DefaultMissedCallChannel(private val notificationChannels: NotificationChannels) : MissedCallChannel {
    override fun id(): String = notificationChannels.getChannelForIncomingCall(ring = false)
}
