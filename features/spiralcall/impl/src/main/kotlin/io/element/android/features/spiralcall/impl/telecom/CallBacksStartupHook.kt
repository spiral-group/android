/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.app.Activity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import io.element.android.features.enterprise.api.AppStartupHook
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Makes the redial table at the app's start, so that it hears every sign-out of this process, and drops the redials of the accounts that
 * signed out in a process that never made it (the T3 review; as T2's `ContactMatchesStartupHook`). An account list that can't be
 * read is no sign-out: nothing is dropped.
 */
@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class)
class CallBacksStartupHook(
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
    private val sessionStore: SessionStore,
    private val table: CallBackTable,
) : AppStartupHook {
    private val started = AtomicBoolean(false)

    /** Once per process: `MainActivity` runs the hooks at each `onCreate`. */
    override suspend fun onAppStartup(activity: Activity) {
        if (!started.compareAndSet(false, true)) return
        appCoroutineScope.launch {
            runCatchingExceptions { sessionStore.getAllSessions() }
                .onSuccess { sessions -> table.retainOnly(sessions.map { SessionId(it.userId) }.toSet()) }
                .onFailure { Timber.w("The accounts couldn't be read for the calls' redials: %s", it.javaClass.simpleName) }
        }
    }
}
