/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import android.os.SystemClock
import dev.zacsweers.metro.Inject
import io.element.android.appnav.LoggedInFlowNode
import io.element.android.features.links.api.PhonePageReturns
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiralcontacts.api.PhoneLinkAccounts
import io.element.android.libraries.spiralcontacts.api.PhoneLinkEnd
import io.element.android.libraries.spirallinks.PhoneLinkReturn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** What the server gives a code. */
private val CODE_LIFE = 10.minutes

/** How the code of a page nobody here asked for ended. One that ends as the last one did is another notice. */
class PhoneLinkNotice(val end: PhoneLinkEnd)

/**
 * A phone number the browser's page confirmed (ADR-0100 § 1). The account that asked for the page finishes, and comes on screen for it, with the
 * number's page. A page nobody here asked for goes with the account on screen all the same: the server refuses it, which is what ends somebody
 * else's link. That takes the person nowhere, as any web page can make such a link: the refusal is said where they are ([notice]).
 *
 * With nobody signed in, the newest one waits for the sign-in, in memory alone, and only while its code can live: whoever signs in never
 * asked for it either.
 */
class SpiralPhoneLinkRoute(
    private val accounts: PhoneLinkAccounts,
    private val sessionStore: SessionStore,
    private val pageReturns: PhonePageReturns,
    private val now: () -> Duration,
) {
    @Inject
    constructor(
        accounts: PhoneLinkAccounts,
        sessionStore: SessionStore,
        pageReturns: PhonePageReturns,
    ) : this(accounts, sessionStore, pageReturns, { SystemClock.elapsedRealtime().milliseconds })

    private var waiting: Pair<PhoneLinkReturn.Confirmed, Duration>? = null
    private val mutableNotice = MutableStateFlow<PhoneLinkNotice?>(null)
    val notice: StateFlow<PhoneLinkNotice?> = mutableNotice.asStateFlow()

    /**
     * What there is to send of a page that came back; null after a cancel, and for what only a newer app knows. The page closes, if [link] is its own:
     * any web page can make a link to this address, and none may have the person start over.
     */
    suspend fun receive(link: PhoneLinkReturn): PhoneLinkReturn.Confirmed? {
        link.nonce?.let { accounts.accountOf(it) }?.let { pageReturns.onReturned(it.value) }
        return link as? PhoneLinkReturn.Confirmed
    }

    /**
     * Sends the code. The account's screens when one here asked for the page, to show how it went; null for a page nobody here asked for, whose
     * end is told in [notice] and waited for in [scope], and when it waits for a sign-in.
     */
    suspend fun send(link: PhoneLinkReturn.Confirmed, scope: CoroutineScope, attachSession: suspend (SessionId) -> LoggedInFlowNode): LoggedInFlowNode? {
        link.nonce?.let { accounts.accountOf(it) }?.let { asked -> return attachSession(asked).apply { finishPhoneLink(link.code) } }
        val shown = sessionStore.getLatestSession()?.let { SessionId(it.userId) }
        if (shown == null) {
            waiting = link to now()
            return null
        }
        val loggedIn = attachSession(shown)
        scope.launch { loggedIn.finishUnaskedPhoneLink(link.code)?.let { mutableNotice.value = PhoneLinkNotice(it) } }
        return null
    }

    /** As [send], what waited for this sign-in. */
    suspend fun sendWaiting(scope: CoroutineScope, attachSession: suspend (SessionId) -> LoggedInFlowNode) {
        val (link, since) = waiting ?: return
        if (now() - since < CODE_LIFE) send(link, scope, attachSession)
        if (waiting?.first == link) waiting = null
    }

    /** It was there long enough, or the person closed it. */
    fun onNoticeGone(notice: PhoneLinkNotice) {
        mutableNotice.compareAndSet(notice, null)
    }

    fun hasWaiting(): Boolean = waiting != null

    fun drop() {
        waiting = null
    }
}
