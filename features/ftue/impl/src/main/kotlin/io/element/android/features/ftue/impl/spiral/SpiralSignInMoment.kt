/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import android.os.Process
import android.os.SystemClock
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore

/** Whether the account signed in during this process: then a first run is going on, and it may wait for the consent read. */
fun interface SpiralSignInMoment {
    suspend fun isInThisProcess(sessionId: SessionId): Boolean
}

@ContributesBinding(AppScope::class)
class DefaultSpiralSignInMoment(
    private val sessionStore: SessionStore,
) : SpiralSignInMoment {
    override suspend fun isInThisProcess(sessionId: SessionId): Boolean {
        val signedInAt = sessionStore.getSession(sessionId.value)?.loginTimestamp ?: return false
        return isSinceProcessStart(
            signedInAtMillis = signedInAt.time,
            nowMillis = System.currentTimeMillis(),
            elapsedRealtime = SystemClock.elapsedRealtime(),
            processStartElapsedRealtime = Process.getStartElapsedRealtime(),
        )
    }
}

/** The wall clock of a sign-in against the process's start, which only the clock since boot knows. */
internal fun isSinceProcessStart(
    signedInAtMillis: Long,
    nowMillis: Long,
    elapsedRealtime: Long,
    processStartElapsedRealtime: Long,
): Boolean = signedInAtMillis >= nowMillis - (elapsedRealtime - processStartElapsedRealtime)
