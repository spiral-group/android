/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.preferences.api.store

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.CoroutineScope

/**
 * Spiral's small per-account files: one DataStore over each for the whole process, held at the app's scope, so that a second session
 * graph over the same account (an activity made anew, the app reopened from the launcher, a language or font size changed) works on the
 * same one: DataStore refuses two over one file. The files go when the session is removed.
 */
interface SpiralSessionDataStores {
    /**
     * The file of [sessionId], seen by the session whose coroutine scope is [sessionScope] (the Matrix client's, which sign-out cancels):
     * once that session is gone the store reads nothing and writes nothing, and a session already gone gets nothing live.
     */
    fun get(sessionId: SessionId, file: SpiralSessionFile, sessionScope: CoroutineScope): DataStore<Preferences>
}

/** The files, `session_<hash>_<name>`; the names are the ones each already had, so nothing is moved. */
enum class SpiralSessionFile(val fileName: String) {
    /** The feed's last answer, on or off. */
    FeedAnswer("spiral-feed"),

    /** What this device knows of the account's invite welcome. */
    InviteWelcome("spiral-invite-welcome"),

    /** The last good answer about the account's ways in. */
    SignInMethods("sign-in-methods"),

    /** Interactive posts' private corners: one JSON object per post, kept on this phone only (W9 § 3.2). */
    PostPrivate("spiral-post-private"),

    /** Whether the account has a phone number, without the number. */
    OwnPhoneNumber("spiral-own-phone-number"),

    /** Whether the account was told what is sent of the phone's contacts, and went on. */
    ContactsWords("spiral-contacts-words"),

    /** Which link to confirm a phone number the account asked for last, by its nonce. */
    PhoneLink("spiral-phone-link"),

    /** The Matrix user IDs of the account's own assistants, as the platform's list had them last. */
    OwnAgents("spiral-own-agents"),
}
