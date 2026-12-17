/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.call.impl.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.annotation.VisibleForTesting
import dev.zacsweers.metro.Inject
import io.element.android.features.call.impl.di.CallBindings
import io.element.android.features.call.impl.spiral.callNotificationData
import io.element.android.features.call.impl.spiral.ringDeadline
import io.element.android.features.call.impl.spiral.ringId
import io.element.android.features.call.impl.spiral.toRing
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.di.annotations.AppCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Broadcast receiver to decline the incoming call.
 *
 * AGENT-PLATFORM: Spiral's ring (K1-K3 § 6.3 rows 5 and 9). Every intent carries the ring's data, so a decline still goes
 * out after the process died; the receiver stays alive (`goAsync`) until the registry sent it or handed it to a job within
 * its 8 s. A swipe is a decline before the ring's end and a timeout after it.
 */
class DeclineCallBroadcastReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_NOTIFICATION_DATA = "EXTRA_NOTIFICATION_DATA"

        /** AGENT-PLATFORM: the ring's Decline. */
        const val ACTION_DECLINE = "io.element.android.features.call.DECLINE"

        /** AGENT-PLATFORM: the ring's notification swiped away. */
        const val ACTION_DISMISS = "io.element.android.features.call.DISMISS"

        @VisibleForTesting
        internal var bindingsOf: (Context) -> CallBindings = { it.bindings() }
    }

    @Inject
    lateinit var registry: CallRegistry // AGENT-PLATFORM

    @AppCoroutineScope
    @Inject lateinit var appCoroutineScope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent?) {
        // AGENT-PLATFORM: the ring as its intent carried it, and its id in the registry
        val ring = intent?.callNotificationData(EXTRA_NOTIFICATION_DATA)?.toRing() ?: return
        val ringId = intent.ringId().orEmpty()
        val isDismiss = intent.action == ACTION_DISMISS
        bindingsOf(context).inject(this)
        val pending = goAsync()
        appCoroutineScope.launch {
            try {
                if (isDismiss) registry.dismissed(ringId, ring, intent.ringDeadline()) else registry.decline(ringId, ring)
            } finally {
                pending?.finish()
            }
        }
    }
}
