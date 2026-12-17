/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl

import androidx.core.app.NotificationManagerCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.agecheck.api.AppClosed
import io.element.android.features.agecheck.api.AppClosedState
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.spiralpush.api.SpiralPushStateCheck
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What closing does beside the screen: every notification that is shown goes, and the push registrations with them; when the app opens
 * again they come back. What may be shown and registered is for their own rules, which read the same [AppClosed]; this only tells them to
 * look now. An app that starts closed does it again, for a removal that had no network.
 */
@Inject
@SingleIn(AppScope::class)
class AppClosedEffects(
    private val appClosed: AppClosed,
    private val notificationManager: NotificationManagerCompat,
    private val pushStateCheck: SpiralPushStateCheck,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
) {
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        appCoroutineScope.launch {
            var wasClosed = false
            appClosed.state.filterNotNull().map { it is AppClosedState.Closed }.distinctUntilChanged().collect { isClosed ->
                if (isClosed) notificationManager.cancelAll()
                if (isClosed || wasClosed) pushStateCheck.checkNow()
                wasClosed = isClosed
            }
        }
    }
}
