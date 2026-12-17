/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.libraries.push.impl.notifications.DefaultNotificationDisplayer
import io.element.android.libraries.push.impl.notifications.NotificationDisplayer
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import io.element.android.services.toolbox.api.systemclock.SystemClock
import io.element.android.services.toolbox.impl.strings.AndroidStringProvider
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock

/** The real presenter and factory over the system's notification manager, as Robolectric gives it. */
fun createSpiralNotificationPresenter(
    context: Context,
    sessionObserver: FakeSessionObserver = FakeSessionObserver(),
    actions: List<NotificationCompat.Action> = emptyList(),
    displayer: NotificationDisplayer? = null,
    activeNotifications: SpiralActiveNotifications? = null,
    clock: SystemClock = FakeSystemClock(),
): SpiralNotificationPresenter {
    val notificationManager = NotificationManagerCompat.from(context)
    return SpiralNotificationPresenter(
        factory = aSpiralNotificationFactory(context, actions),
        displayer = displayer ?: DefaultNotificationDisplayer(context, notificationManager),
        activeNotifications = activeNotifications ?: DefaultSpiralActiveNotifications(notificationManager),
        sessionObserver = sessionObserver,
        clock = clock,
    )
}

fun aSpiralNotificationFactory(context: Context, actions: List<NotificationCompat.Action> = emptyList()) = SpiralNotificationFactory(
    context = context,
    stringProvider = AndroidStringProvider(context.resources),
    buildMeta = aBuildMeta(applicationName = "Spiral"),
    intentFactory = SpiralIntentFactory(context) { _, _ -> Intent(context, Activity::class.java).setAction(Intent.ACTION_VIEW) },
    approvalActions = { _, _, _ -> actions },
)
