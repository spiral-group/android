/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.content.Context
import androidx.core.content.edit
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.SessionId

/**
 * What the card remembers across processes so that a person's removal of Spiral's account in the phone's settings holds (operator,
 * T4 review): whether the app wrote the account, and the Spiral accounts whose card the person removed. Read and written only by
 * [ContactCardMirror], under its lock.
 */
interface ContactCardMemory {
    /** The app added the account and has not removed it since: its absence now is the person's doing. */
    var accountWritten: Boolean

    /** Spiral's accounts whose card the person removed, until phone lookup is turned off for them. */
    var declined: Set<SessionId>
}

/** A file of the app's own; it names accounts by their MXID, as the session store does, and is never read by another app. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidContactCardMemory(@ApplicationContext private val context: Context) : ContactCardMemory {
    private val preferences by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    override var accountWritten: Boolean
        get() = preferences.getBoolean(WRITTEN, false)
        set(value) = preferences.edit { putBoolean(WRITTEN, value) }

    override var declined: Set<SessionId>
        get() = preferences.getStringSet(DECLINED, null).orEmpty().map(::SessionId).toSet()
        set(value) = preferences.edit { putStringSet(DECLINED, value.map { it.value }.toSet()) }

    private companion object {
        const val FILE = "spiral_contact_card"
        const val WRITTEN = "account_written"
        const val DECLINED = "declined"
    }
}
