/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import android.app.Activity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import io.element.android.features.enterprise.api.AppStartupHook
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiralcontacts.api.ContactMatchStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Makes the match store at the app's start, so that it hears every sign-out of this process, and from then on keeps matches only for
 * accounts signed in with a valid token. A forced sign-out (a `401`: the account signed out from another device, a lost phone) keeps
 * the session's row until the person goes through the Signed-out screen (`RustClientSessionDelegate` marks the token invalid, the
 * session is not removed), so the row's removal alone would come too late. The same pass at the start takes what accounts signed
 * out in a process that never made the store left.
 */
@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class)
class ContactMatchesStartupHook(
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
    private val sessionStore: SessionStore,
    private val contactMatchStore: ContactMatchStore,
) : AppStartupHook {
    private val started = AtomicBoolean(false)

    /** Once per process: `MainActivity` runs the hooks at each `onCreate`, and the watcher lives as long as the process. */
    override suspend fun onAppStartup(activity: Activity) {
        if (!started.compareAndSet(false, true)) return
        appCoroutineScope.launch {
            sessionStore.sessionsFlow()
                .map { sessions -> sessions.map { SessionId(it.userId) to it.isTokenValid } }
                .distinctUntilChanged()
                .collect { sessions ->
                    // A clear, not only the sweep: it also refuses a refresh of that account that is still running
                    sessions.filterNot { (_, isTokenValid) -> isTokenValid }.forEach { (sessionId, _) -> contactMatchStore.clear(sessionId) }
                    contactMatchStore.retainOnly(sessions.filter { (_, isTokenValid) -> isTokenValid }.map { it.first }.toSet())
                }
        }
    }
}
