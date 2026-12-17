/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import androidx.core.app.NotificationManagerCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.agecheck.api.AppClosed
import io.element.android.features.agecheck.api.isClosed
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.pushstore.api.UserPushStoreFactory
import io.element.android.libraries.spiralpush.api.SpiralChannels
import io.element.android.libraries.spiralpush.api.SpiralNotificationsAllowed
import kotlinx.coroutines.flow.first

@ContributesBinding(AppScope::class)
class DefaultSpiralNotificationsAllowed(
    private val userPushStoreFactory: UserPushStoreFactory,
    private val notificationManager: NotificationManagerCompat,
    private val appClosed: AppClosed,
) : SpiralNotificationsAllowed {
    // A closed app has no push registration; the state check registers again once it opens
    override suspend fun invoke(sessionId: SessionId): Boolean =
        !appClosed.isClosed() && userPushStoreFactory.getOrCreate(sessionId).getNotificationEnabledForDevice().first() &&
            notificationManager.areNotificationsEnabled()

    override suspend fun direct(sessionId: SessionId): Boolean =
        invoke(sessionId) && DIRECT_CHANNELS.any { id -> notificationManager.isOn(id) }

    // A channel not made yet will be made as the app wants it; below Android 8 there are none
    private fun NotificationManagerCompat.isOn(channelId: String): Boolean =
        getNotificationChannelCompat(channelId)?.importance != NotificationManagerCompat.IMPORTANCE_NONE

    private companion object {
        val DIRECT_CHANNELS = listOf(SpiralChannels.APPROVALS, SpiralChannels.FEED)
    }
}
