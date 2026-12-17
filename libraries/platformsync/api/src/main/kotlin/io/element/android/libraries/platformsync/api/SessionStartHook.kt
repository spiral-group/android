/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.platformsync.api

/**
 * Something of a session that lives as long as the session's screens do. Each is in the session's set of them.
 *
 * Neither call suspends or throws. They come in pairs, and there can be several pairs: the screens can be made anew.
 *
 * A hook is made once per Matrix client (`PerClientObject`), so that every session graph made over the client has the same one: an
 * activity made anew in the same language (a font or display size; the app takes a rotation and dark mode itself) then hands the screens
 * over without an end and a start (`SpiralSessionEnterpriseService`). A hook made per graph would still be ended and started, but then so
 * would every other hook.
 */
interface SessionStartHook {
    /** The session's screens are there. */
    fun onSessionStarted()

    /**
     * The session's screens are gone: a sign-out, another account, the app's screens closed, or made anew in another language. Nothing the
     * hook holds of the person is kept.
     */
    fun onSessionEnded()
}
