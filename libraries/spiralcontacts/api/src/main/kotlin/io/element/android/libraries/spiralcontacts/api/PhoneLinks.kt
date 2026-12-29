/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.api

import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/**
 * Adding or changing the account's number (ADR-0100 § 1). A page of ours in the browser confirms it and puts it nowhere; its way back to the app
 * carries a one-time code, and the number goes on the account that sends it, if that account asked for the page.
 */
interface PhoneLinks {
    /** How the code that came back is doing. */
    val state: StateFlow<PhoneLinkState>

    /** Asks for a page: its address, opened in the browser and never in a WebView, or null when there is none now. */
    suspend fun start(): String?

    /** Puts the confirmed number on this account. It goes on whatever the screen does, but not while the app is locked. */
    fun finish(code: String)

    /**
     * As [finish], for a page nobody on this phone asked for: the server refuses it, which is what ends somebody else's link. [state] says
     * nothing of it, as no screen here waits for it.
     *
     * @return how it ended; null once the number is on the account, and for a code that is on its way already.
     */
    suspend fun finishUnasked(code: String): PhoneLinkEnd?

    /** The code that couldn't be sent, once more. */
    fun sendAgain()

    /** The person has read how it ended. */
    fun dismiss()
}

sealed interface PhoneLinkState {
    /** Nothing on its way, and nothing to say: also once the number is on the account, which the number itself says. */
    data object Idle : PhoneLinkState

    data object Finishing : PhoneLinkState

    data class Ended(val end: PhoneLinkEnd) : PhoneLinkState
}

/** Why the number isn't on the account. */
enum class PhoneLinkEnd {
    /** Another account asked for the page. The link is dead now. */
    OtherAccount,

    /** It has to be started again: the ten minutes are over, the link was finished or refused before, or the account's token was refused. */
    Expired,

    /** The number came to another account less than 7 days ago. */
    Taken,

    TooManyTries,

    /** The answer didn't come, or the server couldn't give one: the same code can be sent again. */
    NotSent,

    Failed,
}

/** Which account asked for a page, for the way back to find it: also in a new process, and with another account on screen. */
interface PhoneLinkAccounts {
    /** Only the account's newest page: asking for it ended the one before. [sessionScope] is the account's Matrix client's. */
    suspend fun remember(sessionId: SessionId, nonce: String, sessionScope: CoroutineScope)

    /** Null when no account signed in here asked for it. */
    suspend fun accountOf(nonce: String): SessionId?
}
