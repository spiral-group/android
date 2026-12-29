/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import dev.zacsweers.metro.Inject
import io.element.android.features.call.api.CallData
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.flatMap
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiralcontacts.api.ContactMatchStore
import io.element.android.libraries.spirallinks.SpiralLinks
import kotlinx.coroutines.withContext
import timber.log.Timber

/** What a tap on a row leads to. */
sealed interface ContactAction {
    data class Call(val callData: CallData) : ContactAction

    data class OpenChat(val sessionId: SessionId, val roomId: RoomId) : ContactAction

    /**
     * No direct chat with the person yet: their profile in Spiral, which has its own Message and Call, through the app's own link to a
     * person (the route a link to them takes inside the app). Nothing is created from here.
     */
    data class OpenProfile(val url: String) : ContactAction {
        override fun toString(): String = "OpenProfile"
    }

    /** Not one of Spiral's rows: nothing is done. */
    data object Refused : ContactAction

    /** No account is signed in with a valid token: the app opens to sign in, with a message. */
    data object SignedOut : ContactAction

    /** No signed-in account matches this row any more: the app opens with a message. */
    data object NotMatched : ContactAction

    /** No direct chat with a person this build can't link to (another server's): the app opens with a message. */
    data class NoChat(val sessionId: SessionId) : ContactAction

    /** The match store, the provider or the client failed: the app opens with a message. */
    data object Failed : ContactAction

    /** More than one person answers (a number two people share, T5): nobody is called, the app opens on its chats. */
    data object Ambiguous : ContactAction
}

/**
 * Reads the tapped row from the provider, finds which signed-in account matched its person, and that account's direct chat with
 * them; without one, the person's profile. Never creates a chat, and starts nothing for a row that isn't Spiral's, or isn't of the
 * kind the tap's entry takes.
 */
@Inject
class ContactActionResolver(
    private val provider: ContactCardProvider,
    private val ids: ContactCardIds,
    private val sessionStore: SessionStore,
    private val store: ContactMatchStore,
    private val clientProvider: MatrixClientProvider,
    private val spiralLinks: SpiralLinks,
    private val dispatchers: CoroutineDispatchers,
) {
    /** Off the main thread: the provider, the store and the ids' secret are all files. */
    suspend fun resolve(tap: ContactTap): ContactAction = withContext(dispatchers.io) { resolveRow(tap) }

    /**
     * An interaction the system sent for a person of the People Directory (T5): the same chat, call or profile as a tap on their card
     * row. [person] `null`: not listed now, so the same message as a row no longer matched.
     */
    suspend fun resolve(person: DirectoryPerson?, kind: CardKind): ContactAction = withContext(dispatchers.io) {
        when {
            person != null -> chatWith(person.sessionId, person.userId, kind)
            sessionStore.getAllSessions().none { it.isTokenValid } -> ContactAction.SignedOut
            else -> ContactAction.NotMatched
        }
    }

    private suspend fun resolveRow(tap: ContactTap): ContactAction {
        val row = provider.tappedRow(tap.dataId).getOrElse {
            Timber.w("The tapped contact row could not be read: ${it.javaClass.simpleName}")
            return ContactAction.Failed
        } ?: return ContactAction.Refused
        // The kind the tap's entry allowed, not another row's id sent through it
        if (row.kind != tap.kind) return ContactAction.Refused
        val sessions = sessionStore.getAllSessions().filter { it.isTokenValid }.map { SessionId(it.userId) }
        if (sessions.isEmpty()) return ContactAction.SignedOut
        var failed = false
        for (sessionId in sessions) {
            val matches = store.all(sessionId).getOrNull()
            if (matches == null) failed = true
            val match = matches?.firstOrNull { ids.of(sessionId, it.userId, it.number) == row.sourceId }
            if (match != null) return chatWith(sessionId, match.userId, row.kind)
        }
        // A store that couldn't be read may hold the match
        return if (failed) ContactAction.Failed else ContactAction.NotMatched
    }

    private suspend fun chatWith(sessionId: SessionId, userId: UserId, kind: CardKind): ContactAction {
        val found = clientProvider.getOrRestore(sessionId).flatMap { it.findDM(userId) }
        val roomId = found.getOrElse {
            Timber.w("The direct chat could not be found: ${it.javaClass.simpleName}")
            return ContactAction.Failed
        }
        roomId ?: return profileOf(userId)?.let { ContactAction.OpenProfile(it) } ?: ContactAction.NoChat(sessionId)
        return when (kind) {
            CardKind.CALL -> ContactAction.Call(CallData(sessionId, roomId, isAudioCall = true))
            CardKind.VIDEO -> ContactAction.Call(CallData(sessionId, roomId, isAudioCall = false))
            CardKind.MESSAGE -> ContactAction.OpenChat(sessionId, roomId)
        }
    }

    /** The app's own link to [userId], as a link to them opens inside the app; `null` for a person of another server. */
    private fun profileOf(userId: UserId): String? = spiralLinks.userRoute(userId.value)?.let(spiralLinks::schemeUrl)
}
