/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl

import android.app.Activity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import io.element.android.features.enterprise.api.AppStartupHook
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.spiralpush.api.SpiralNotificationChannels
import io.element.android.libraries.spiralpush.impl.approval.ApprovalActionReporter
import io.element.android.libraries.spiralpush.impl.notifications.SpiralNotificationPresenter
import io.element.android.libraries.spiralpush.impl.registration.SpiralPushStateWatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * At the app's start the channels are created, so that all of them are in the system settings before the first push, and the
 * direct notifications' presenter starts listening for sign-outs, and the taps on approvals' buttons whose answer was lost are told at
 * each foreground. The hook
 * is called on the main thread (`MainActivity`'s lifecycle scope): it only starts the work, which goes on off the main thread.
 */
@ContributesIntoSet(AppScope::class)
class SpiralPushStartupHook(
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
    private val spiralNotificationChannels: SpiralNotificationChannels,
    private val spiralPushStateWatcher: SpiralPushStateWatcher,
    private val approvalActionReporter: ApprovalActionReporter,
    // Made here so that it hears every sign-out of this process, also before any push came, and takes the account's notifications away
    @Suppress("unused") private val spiralNotificationPresenter: SpiralNotificationPresenter,
) : AppStartupHook {
    override suspend fun onAppStartup(activity: Activity) {
        appCoroutineScope.launch { spiralNotificationChannels.create() }
        spiralPushStateWatcher.start()
        approvalActionReporter.start()
    }
}
