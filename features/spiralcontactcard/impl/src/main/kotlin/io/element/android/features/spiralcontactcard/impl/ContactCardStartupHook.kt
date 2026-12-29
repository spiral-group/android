/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)

package io.element.android.features.spiralcontactcard.impl

import android.app.Activity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import io.element.android.features.enterprise.api.AppStartupHook
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.ContactMatchStore
import io.element.android.libraries.spiralcontacts.api.PhoneBookChanges
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds

/**
 * From the app's start, the card follows the match store of the accounts signed in with a valid token: a refresh, a match gone, a
 * sign-out or an account's deletion (both clear the store and remove the session) change it at once. The first pass also takes what
 * a revoked contacts permission or a sign-out in another process left.
 *
 * While the card follows the book (the contacts permission, an account signed in with phone lookup's matches, not kept off by the
 * person) the phone's contacts are observed too, so that what changes there reaches the card and the People Directory without a
 * restart: a book contact deleted (its rows go), renamed (the directory serves the book's name), Spiral's account removed in the
 * phone's settings (kept off). A burst of changes, as a contacts sync writes, makes one pass, [BOOK_PAUSE] after the last. Nothing is
 * observed otherwise, and the observer goes at a sign-out, with its number removed, once the permission is found gone, or once the
 * account is kept off. Only while the app's process runs: a process started for the contacts app (the sync adapter, the directory's
 * provider) observes nothing.
 */
@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class)
class ContactCardStartupHook(
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
    private val accounts: CardAccounts,
    private val store: ContactMatchStore,
    private val mirror: ContactCardMirror,
    private val phoneBook: PhoneBookChanges,
) : AppStartupHook {
    private val started = AtomicBoolean(false)
    private val bookChanged = AtomicBoolean(false)

    companion object {
        /** A contacts sync writes in bursts: the card's pass runs once this long after the last change. */
        val BOOK_PAUSE = 2.seconds
    }

    /** Once per process: `MainActivity` runs the hooks at each `onCreate`. */
    override suspend fun onAppStartup(activity: Activity) {
        if (!started.compareAndSet(false, true)) return
        appCoroutineScope.launch {
            accounts.signedIn()
                .distinctUntilChanged()
                .flatMapLatest(::matchesOf)
                .flatMapLatest(::passes)
                .collect { matches ->
                    // A book change seen before this pass is told by it, even when new matches replaced the pass it was waiting for
                    if (bookChanged.getAndSet(false)) mirror.mirrorAfterBookChange(matches) else mirror.mirror(matches)
                }
        }
    }

    /**
     * A pass for [matches], then, while the card follows the book ([ContactCardMirror.follows]), one after each pause in its changes.
     * The observer goes as soon as the card no longer follows: the permission gone (that pass empties the card), or Spiral's account
     * found removed in the phone's settings (that pass keeps it off). With every matched book contact gone it stays, so that a contact
     * restored in the book brings its card back.
     */
    private fun passes(matches: Result<Map<SessionId, List<ContactMatch>>>): Flow<Result<Map<SessionId, List<ContactMatch>>>> = flow {
        emit(matches)
        if (!mirror.follows(matches)) return@flow
        emitAll(
            phoneBook.changes()
                .onEach { bookChanged.set(true) }
                .debounce(BOOK_PAUSE)
                .transformWhile {
                    emit(matches)
                    mirror.follows(matches)
                }
        )
    }

    private fun matchesOf(sessionIds: List<SessionId>): Flow<Result<Map<SessionId, List<ContactMatch>>>> {
        if (sessionIds.isEmpty()) return flowOf(Result.success(emptyMap()))
        return combine(sessionIds.map { id -> store.observe(id).map { id to it } }) { reads ->
            reads.firstNotNullOfOrNull { (_, read) -> read.exceptionOrNull() }?.let { Result.failure(it) }
                ?: Result.success(reads.associate { (id, read) -> id to read.getOrThrow() })
        }
    }
}

/** The accounts whose matches the card holds. */
fun interface CardAccounts {
    fun signedIn(): Flow<List<SessionId>>
}

/** The accounts signed in with a valid token, as they change. */
@ContributesBinding(AppScope::class)
class DefaultCardAccounts(private val sessionStore: SessionStore) : CardAccounts {
    override fun signedIn(): Flow<List<SessionId>> =
        sessionStore.sessionsFlow().map { sessions -> sessions.filter { it.isTokenValid }.map { SessionId(it.userId) }.distinct() }
}
