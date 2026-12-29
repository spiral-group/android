/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import android.content.ContentResolver
import android.content.Context
import android.media.AudioAttributes
import android.provider.Settings
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationChannelGroupCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.appconfig.NotificationConfig
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.push.impl.notifications.channels.NotificationChannels
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralpush.api.SpiralChannels
import io.element.android.libraries.spiralpush.api.SpiralNotificationChannels
import io.element.android.services.toolbox.api.strings.StringProvider
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import io.element.android.libraries.push.impl.R as PushR

/**
 * The channels of AD35, as the system settings list them:
 *
 * | Channel | Id | Importance | Sound | Dot |
 * |---|---|---|---|---|
 * | Messages | upstream's noisy one, versioned by the sound picked in the settings | HIGH | that sound | yes |
 * | Quiet messages | upstream's silent one | LOW | none | yes |
 * | Calls: incoming | upstream's ringing one, versioned by the ringtone | MAX | the ringtone | yes |
 * | Calls: waiting | [SpiralChannels.CALL_WAITING] | HIGH | none, one short vibration | no |
 * | Calls: ongoing | [SpiralChannels.ONGOING_CALL] | DEFAULT, so the lock screen shows it | none, no vibration | no |
 * | Approvals | [SpiralChannels.APPROVALS] | HIGH | the phone's notification sound | no |
 * | Your move | [SpiralChannels.YOUR_MOVE] | HIGH, as Messages | the bundled message tone | yes |
 * | Feed | [SpiralChannels.FEED] | LOW | none, no vibration | no |
 *
 * Creating a channel that exists changes only its name and description (and gives it a group it had none of), so the names
 * follow the app's language at each start while importance, sound and the rest stay what the person chose.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultSpiralNotificationChannels(
    private val notificationManager: NotificationManagerCompat,
    private val notificationChannels: NotificationChannels,
    private val stringProvider: StringProvider,
    @ApplicationContext private val context: Context,
    private val dispatchers: CoroutineDispatchers,
) : SpiralNotificationChannels {
    private val mutex = Mutex()
    private var created = false

    override suspend fun create() = mutex.withLock {
        if (created) return@withLock
        runCatchingExceptions {
            withContext(dispatchers.io) {
                // The group first: the ringing channel, upstream's, names it, and a channel can't name a group that doesn't exist
                notificationManager.createNotificationChannelGroup(
                    NotificationChannelGroupCompat.Builder(SpiralChannels.CALLS_GROUP)
                        .setName(stringProvider.getString(SpiralStrings.screen_agent_settings_calls_title))
                        .build()
                )
                notificationChannels.createNotificationChannels()
                notificationManager.createNotificationChannelsCompat(spiralChannels())
                notificationManager.deleteNotificationChannel(SILENT_ONGOING_CALL)
            }
        }
            .onSuccess { created = true }
            .onFailure { Timber.e(it, "The notification channels were not created") }
        Unit
    }

    private fun spiralChannels(): List<NotificationChannelCompat> {
        val accentColor = NotificationConfig.NOTIFICATION_ACCENT_COLOR
        val sonification = AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .build()
        return listOf(
            NotificationChannelCompat.Builder(SpiralChannels.CALL_WAITING, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(stringProvider.getString(SpiralStrings.notification_channel_call_waiting))
                .setGroup(SpiralChannels.CALLS_GROUP)
                .setSound(null, null)
                .setVibrationEnabled(true)
                .setVibrationPattern(CALL_WAITING_VIBRATION)
                .setShowBadge(false)
                .build(),
            NotificationChannelCompat.Builder(SpiralChannels.ONGOING_CALL, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(stringProvider.getString(SpiralStrings.notification_channel_ongoing_call))
                .setGroup(SpiralChannels.CALLS_GROUP)
                .setSound(null, null)
                .setVibrationEnabled(false)
                .setShowBadge(false)
                .build(),
            NotificationChannelCompat.Builder(SpiralChannels.APPROVALS, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(stringProvider.getString(SpiralStrings.spiral_notification_channel_approvals))
                .setSound(Settings.System.DEFAULT_NOTIFICATION_URI, sonification)
                .setVibrationEnabled(true)
                .setLightsEnabled(true)
                .setLightColor(accentColor)
                .setShowBadge(false)
                .build(),
            NotificationChannelCompat.Builder(SpiralChannels.YOUR_MOVE, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(stringProvider.getString(SpiralStrings.notification_interactive_post_your_move))
                .setSound(bundledMessageSoundUri(), sonification)
                .setVibrationEnabled(true)
                .setLightsEnabled(true)
                .setLightColor(accentColor)
                .setShowBadge(true)
                .build(),
            NotificationChannelCompat.Builder(SpiralChannels.FEED, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(stringProvider.getString(SpiralStrings.screen_home_tab_feed))
                .setSound(null, null)
                .setVibrationEnabled(false)
                .setShowBadge(false)
                .build(),
        )
    }

    // The tone Messages has by default, as upstream builds its address (`DefaultNotificationChannels.bundledMessageSoundUri`)
    private fun bundledMessageSoundUri() = "${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/${PushR.raw.message}".toUri()

    private companion object {
        /** 1.0.0's ongoing-call channel, silent; importance can't be raised on a channel that exists, so another took its place. */
        const val SILENT_ONGOING_CALL = "call_foreground_service_channel"

        /** One short buzz: a second call rings into the live one (K1–K3 § 6.4). */
        val CALL_WAITING_VIBRATION = longArrayOf(0, 200)
    }
}
