/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import io.element.android.features.spiralcall.core.TelecomEnd
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import kotlinx.coroutines.flow.Flow

/**
 * Core-Telecom's `CallsManager` as [DefaultCallTelecom] uses it: a seam, so the calls' rules are tested without Telecom. The real one
 * is [AndroidTelecomPlatform]; it alone knows Telecom's constants.
 */
interface TelecomPlatform {
    /** Registers the app with Telecom, once. False: our calls stay the app's own (API < 34, no telecom, refused). */
    fun register(): Boolean

    /**
     * Adds a call and suspends until Telecom is done with it. [onReady] gets its control once Telecom took it. Throws when Telecom
     * doesn't take it, whatever the reason: the call is then the app's own.
     */
    suspend fun addCall(call: TelecomCallAttributes, callbacks: TelecomCallbacks, onReady: (TelecomControl) -> Unit)
}

/**
 * A call as Telecom is told of it. [subject]: who it is with, for the system's call log and its redial (T3); [log]: the row it makes
 * there, or null to leave it out (below Android 16.1, or a call the registry couldn't describe); [ring]: its own in the account's call
 * history, null for a call of ours, whose ring the room has only later.
 */
data class TelecomCallAttributes(
    val title: String,
    val isIncoming: Boolean,
    val isVideo: Boolean,
    val subject: CallSubject? = null,
    val log: TelecomLogEntry? = null,
    val ring: SpiralCallQuery? = null,
)

/** What Telecom asks of a call: each must return within 5 s, and throw when it can't be done (§ 2). */
interface TelecomCallbacks {
    suspend fun onAnswer()

    /** [isRejected]: the person turned the call down (a headset's reject, REJECTED); any other end is Telecom's own. */
    suspend fun onDisconnect(isRejected: Boolean)

    suspend fun onSetActive()

    suspend fun onSetInactive()
}

/** One call's control in Telecom. Each request answers whether Telecom did it; none throws for Telecom's refusal. */
interface TelecomControl {
    /** The UUID Telecom gave the call (`CallControlScope.getCallId`): a redial from its call-log row carries it (T3). */
    val callId: String

    suspend fun answer(isVideo: Boolean): Boolean

    suspend fun setActive(): Boolean

    suspend fun setInactive(): Boolean

    suspend fun disconnect(end: TelecomEnd): Boolean

    suspend fun requestEndpoint(key: String): Boolean

    val endpoints: Flow<List<TelecomEndpoint>>

    val currentEndpoint: Flow<TelecomEndpoint?>
}
