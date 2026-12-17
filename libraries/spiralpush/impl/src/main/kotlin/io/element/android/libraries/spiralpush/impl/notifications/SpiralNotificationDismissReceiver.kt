/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.bindings

/**
 * A feed notification swiped away, from its delete intent. Not exported, so no other app can send it one of its own; a notification
 * listener the person allowed can still replay the app's own delete intent, and the worst it can do is take one tag out of the few
 * seconds' count of that account's summary. The work runs off the main thread, within the broadcast's time.
 */
class SpiralNotificationDismissReceiver : BroadcastReceiver() {
    @Inject lateinit var handler: SpiralNotificationDismissHandler

    override fun onReceive(context: Context, intent: Intent) {
        context.bindings<SpiralNotificationDismissBindings>().inject(this)
        handler.receive(intent) { goAsync()::finish }
    }
}

@ContributesTo(AppScope::class)
interface SpiralNotificationDismissBindings {
    fun inject(receiver: SpiralNotificationDismissReceiver)
}
