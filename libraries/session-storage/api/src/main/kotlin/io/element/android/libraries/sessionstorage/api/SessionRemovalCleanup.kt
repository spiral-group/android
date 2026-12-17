/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.sessionstorage.api

/**
 * What a session leaves on the device besides its row, removed with it: called by the store's [SessionStore.removeSession] itself, in
 * every process and wherever the session is removed from (a sign-out, the signed-out screen at the next launch), not by a listener that
 * may be registered too late.
 */
interface SessionRemovalCleanup {
    suspend fun onSessionRemoved(userId: String)
}
