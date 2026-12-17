/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.rtc

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.notification.CallIntent
import kotlinx.coroutines.flow.Flow
import java.io.Closeable

/**
 * This user's participation in a room's call (MatrixRTC). Nothing here may be logged except ids: see the types' `toString`.
 *
 * Cancelling a caller of [join] cancels the join: the SDK then publishes and rings nothing more, and withdraws what it published.
 * Cancelling a caller of [leave], [updateCallIntent] or [updateLanguage] ends its wait, not the action.
 */
interface SpiralRtcSession : Closeable {
    /** The name this device has on the media server. */
    val ownIdentity: String

    /**
     * Every update since the session was created, in order, none lost. For one collector. It completes on [close].
     */
    val updates: Flow<SpiralRtcUpdate>

    suspend fun isJoined(): Result<Boolean>

    /**
     * Publishes the membership and starts driving the session. A second call does nothing. One still under way on [close] is undone, and
     * then answers success without having joined. Fails with a [SpiralRtcJoinException] when the SDK's own bounds ended it, with a
     * `ClientException` otherwise; either way nothing stands to leave.
     */
    suspend fun join(configuration: SpiralRtcJoinConfiguration): Result<Unit>

    /** Withdraws the membership. A leave that failed can't be tried again: the membership then stands until it expires. */
    suspend fun leave(): Result<Unit>

    /** The notification event this join sent, if it rang or notified the room. */
    suspend fun notificationEventId(): Result<EventId?>

    suspend fun updateCallIntent(callIntent: CallIntent): Result<Unit>

    /** Publishes a new language, or none. Fails when not joined, and sends nothing if it is already the published one. */
    suspend fun updateLanguage(language: String?): Result<Unit>

    suspend fun transportCredentials(): Result<SpiralRtcCredentials>

    /** Who is in the call now, this device too. Fails while it isn't known whether a participant is in the room. */
    suspend fun memberships(): Result<List<SpiralRtcMembership>>

    /**
     * Stops the updates, leaves if still joined or joining, and frees the session once that and its other actions are over.
     * [leave] first to know how it went.
     */
    override fun close()
}
