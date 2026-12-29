/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import dev.zacsweers.metro.ContributesTo
import io.element.android.features.ftue.api.FtueEntryPoint
import io.element.android.features.logout.api.direct.DirectLogoutView
import io.element.android.features.verifysession.api.OutgoingVerificationEntryPoint
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.eventformatter.api.RoomLatestEventFormatter
import io.element.android.libraries.usersearch.api.UserRepository

/** What Spiral has in place of Element's in a session: a replacement that isn't applied is silent, and a test asks for these. */
@ContributesTo(SessionScope::class)
interface SpiralSessionBindings {
    fun userRepository(): UserRepository

    fun roomLatestEventFormatter(): RoomLatestEventFormatter

    /**
     * The first run's way in (SpiralFtueEntryPoint). Its service, SpiralFtueService, isn't asked for here: it needs the lock screen's
     * encrypted store, which the JVM graph can't open; the walk's S04 shows it bound.
     */
    fun ftueEntryPoint(): FtueEntryPoint

    /** Refuses an agent. */
    fun outgoingVerificationEntryPoint(): OutgoingVerificationEntryPoint

    /** Asks before a sign-out the server can't be told of. */
    fun directLogoutView(): DirectLogoutView
}
