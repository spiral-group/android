/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.zacsweers.metro.Inject
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.SpiralMainIntentProvider
import io.element.android.libraries.spiralpush.api.SpiralTarget

/** What a tap on a direct notification opens: the main activity, on what the notification is about (A13 § 8). */
@Inject
class SpiralIntentFactory(
    @ApplicationContext private val context: Context,
    private val mainIntentProvider: SpiralMainIntentProvider,
) {
    /**
     * Immutable; one per [tag]: the request code is its hash and the data names the session and the target, so two notifications
     * never share one and an update of one replaces only its own.
     */
    fun create(sessionId: SessionId, target: SpiralTarget?, tag: String): PendingIntent = PendingIntent.getActivity(
        context,
        tag.hashCode(),
        mainIntentProvider.intent(sessionId, target),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * What a feed notification swiped away sends: explicit, to the app's own receiver, immutable. The data names the tag, so two
     * notifications never share one whatever their request codes.
     */
    fun dismissed(sessionId: SessionId, tag: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        tag.hashCode(),
        Intent(context, SpiralNotificationDismissReceiver::class.java)
            .setAction(ACTION_DISMISSED)
            .setData(Uri.Builder().scheme(DISMISS_SCHEME).authority(context.packageName).appendPath(tag).build())
            .putExtra(EXTRA_SESSION_ID, sessionId.value)
            .putExtra(EXTRA_TAG, tag),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val ACTION_DISMISSED = "io.element.android.libraries.spiralpush.NOTIFICATION_DISMISSED"
        const val EXTRA_SESSION_ID = "spiral.sessionId"
        const val EXTRA_TAG = "spiral.tag"
        private const val DISMISS_SCHEME = "spiral-dismissed"
    }
}
