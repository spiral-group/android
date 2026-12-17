/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.api

/** The platform's direct pushes: what is not a Matrix event (W1 § 1). Taken before upstream's parser sees them. */
interface SpiralPushReceiver {
    /** Cheap, no I/O. True also for what is ours and must be dropped; false for a Matrix push. */
    fun claims(data: Map<String, String?>): Boolean

    /**
     * Returns when the notification is posted or dropped. Never throws.
     * @param data the push's data, as the provider gives it.
     * @param providerInfo the provider's name, for the push history.
     * @param sentAtMillis when the provider says the push was sent (FCM `RemoteMessage.sentTime`); `null` when it doesn't say.
     */
    suspend fun receive(data: Map<String, String?>, providerInfo: String, sentAtMillis: Long?)

    /** Firebase dropped messages it kept for the phone (A13 § 9.4). */
    suspend fun onDeletedMessages()
}
