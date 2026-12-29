/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.platformsync.api

/**
 * The SDK's platform sync of the session (R1): the stream that keeps the Agents tab and the feed current, its position and its waits.
 * One per session, made over the session's Matrix client, and never used for another account.
 *
 * Every call is quick and never throws. The cores of the stores are the same object's (`FeedCoreFactory`, `AgentsCoreFactory`).
 */
interface PlatformSyncEngine {
    /** The session's screens are there. [inBackground] opens nothing until [setForeground]. A second start does nothing. */
    fun start(inBackground: Boolean)

    /**
     * The session's screens are gone, or the session is signed out: the stream closes. The position is kept, so [start] resumes.
     *
     * A sign-out calls it **before** the logout request (R1): the SDK keeps its tokens after a logout, so the sync can't see it.
     */
    fun stop()

    fun setForeground(isForeground: Boolean)

    /** The app's language, for the stream's `Accept-Language`. A change opens the stream anew. */
    fun setLanguage(language: String?)

    /** The network came back, or is another one: a wait for it ends now, and a stream on the one before is opened anew. Safe on every callback. */
    fun retryNow()
}

/** Where the account's platform is: `null` when its server has none, and then nothing is started. */
fun interface PlatformSyncAddress {
    fun platformUrl(): String?
}
