/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.extensions.runCatchingExceptions
import timber.log.Timber

/**
 * What the shade holds of this app, as the system says. On a device it may lag a post or a cancel just made, so it is never the
 * only source of what the presenter has just done.
 */
fun interface SpiralActiveNotifications {
    /** `null` when the system couldn't say: a failure is not "nothing there". */
    fun read(): List<StatusBarNotification>?
}

@ContributesBinding(AppScope::class)
class DefaultSpiralActiveNotifications(
    private val notificationManager: NotificationManagerCompat,
) : SpiralActiveNotifications {
    override fun read(): List<StatusBarNotification>? = runCatchingExceptions { notificationManager.activeNotifications }
        .onFailure { Timber.w("Could not read the active notifications: ${it.javaClass.simpleName}") }
        .getOrNull()
}
