/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.links.api

import io.element.android.libraries.spirallinks.InviteLookup
import io.element.android.libraries.spirallinks.PendingInvite
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The invitation the app remembers while nobody is signed in (W2, § 4.1): at most one, for the whole app, on disk. It is forgotten when a
 * session starts, and at a sign-out.
 */
interface PendingInviteStore {
    val pending: Flow<PendingInvite?>

    /**
     * Another invitation, opened while one is stored or while a sign-in page is open (operator, 2026-11-27: ask before replacing). It
     * waits for the person's answer on our own screen: until then the stored one and the sign-in stay as they are. Who invites is filled
     * in when the server answers; a dead one is withdrawn.
     */
    val offered: StateFlow<PendingInvite?>

    /**
     * Why the invitation opened last can't be used, while nobody is signed in and there is no other to use: the start screen says it in the
     * invitation's place, instead of forgetting it without a word. In memory alone, without its token.
     */
    val dead: StateFlow<InviteLookup.Dead?>

    /**
     * A link with [token] was opened. While nobody is signed in it is stored, before the server is asked who invites, which follows by
     * itself; or offered, see [offered]. False, and nothing kept, when somebody is signed in: the check and the write are one step.
     */
    suspend fun open(token: String): Boolean

    /** The person chose the offered invitation: it replaces the stored one. */
    suspend fun acceptOffer()

    /** The person kept what they had. */
    suspend fun declineOffer()
}
