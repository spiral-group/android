/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl.lookup

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupReason
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupResult
import io.element.android.libraries.spiralcontacts.api.ContactMatchStore
import io.element.android.libraries.spiralcontacts.api.ContactMatcher
import io.element.android.libraries.spiralcontacts.api.MatchRefresh
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumber
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumberState
import io.element.android.libraries.spiralcontacts.api.PhoneBook
import io.element.android.libraries.spiralcontacts.api.PhoneBookChanges
import io.element.android.libraries.spiralcontacts.api.RoundSaid
import io.element.android.libraries.spiralcontacts.api.said
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.EnumSet
import kotlin.time.Duration.Companion.seconds

/** A contacts sync writes in bursts: the phone book is read once this long after its last change. */
internal val BOOK_PAUSE = 2.seconds

/**
 * What is known of the phone book's people.
 *
 * @property looks how many times the person asked for them, whatever came of it; the end of each is counted.
 * @property isRunning a round is on its way.
 * @property said what the last round that said anything said, one before this start of the app included; null before one did, and since the
 * number or the permission is gone.
 */
data class LookupProgress(val looks: Int = 0, val isRunning: Boolean = false, val said: RoundSaid? = null)

/**
 * Has a round made each time the person opens Contacts or asks for them, and when the phone book changes; whether a round asks the server
 * anything is Rust's to say ([ContactMatcher]), and nothing is held back here. It runs in the session's scope, as one cut between two batches
 * has spent its numbers and stored nothing. One at a time.
 */
@SingleIn(SessionScope::class)
@Inject
class ContactsLookup(
    matrixClient: MatrixClient,
    private val matcher: ContactMatcher,
    private val ownNumber: OwnPhoneNumber,
    private val phoneBook: PhoneBook,
    private val bookChanges: PhoneBookChanges,
    private val store: ContactMatchStore,
    private val words: ContactsWords,
    private val clock: SystemClock,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
) {
    private val sessionId = matrixClient.sessionId

    /** What waits for its round. The same asked twice is one, and none takes another's place. */
    private val waiting = EnumSet.noneOf(PhoneLookupReason::class.java)
    private val wakes = Channel<Unit>(Channel.CONFLATED)

    /** The phone's permission is there, and this account was told what is sent. */
    private val mayReadBook = MutableStateFlow(false)

    private val mutableProgress = MutableStateFlow(LookupProgress())
    val progress: StateFlow<LookupProgress> = mutableProgress.asStateFlow()

    private val worker = sessionCoroutineScope.launch(start = CoroutineStart.LAZY) {
        // Else whoever has nobody on Spiral would be told nothing at each start of the app: a round within the day asks nothing, and says nothing
        val kept = keptWord()
        mutableProgress.update { it.copy(said = kept) }
        for (wake in wakes) {
            while (true) make(next() ?: break)
        }
    }

    /**
     * Whoever is no contact any more loses their match: at once, for what changed while the app didn't run, and after each change of the phone
     * book for as long as this is collected. The same round empties the store when the permission was taken away meanwhile. It asks the server
     * nothing, and the list says nothing of it.
     */
    @OptIn(FlowPreview::class)
    suspend fun followBook() {
        ask(PhoneLookupReason.BookChanged)
        mayReadBook.collectLatest { mayRead ->
            if (mayRead) bookChanges.changes().debounce(BOOK_PAUSE).collect { ask(PhoneLookupReason.BookChanged) }
        }
    }

    /** The person opened Contacts, or came back to it. */
    fun onShown() = ask(PhoneLookupReason.Opened)

    /** The person pulled the list down, tapped Retry, or just allowed the contacts. */
    fun refresh() = ask(PhoneLookupReason.Refreshed)

    private fun ask(reason: PhoneLookupReason) {
        synchronized(waiting) { waiting += reason }
        worker.start()
        wakes.trySend(Unit)
    }

    /** What the store has of the rounds before, as long as it is true. */
    private suspend fun keptWord(): RoundSaid? = store.stored(sessionId).getOrNull()?.lastRound?.takeIf { it.stands(clock.epochMillis()) }?.said

    /** What the person waits for goes first. A refresh asks for all that an opening does. */
    private fun next(): PhoneLookupReason? = synchronized(waiting) {
        val reason = when {
            PhoneLookupReason.Refreshed in waiting -> PhoneLookupReason.Refreshed.also { waiting -= PhoneLookupReason.Opened }
            PhoneLookupReason.Opened in waiting -> PhoneLookupReason.Opened
            else -> waiting.firstOrNull()
        }
        reason?.also { waiting -= it }
    }

    /** One that throws ends itself, and not every later visit of the session. */
    private suspend fun make(reason: PhoneLookupReason) {
        val failure = runCatchingExceptions { if (reason == PhoneLookupReason.BookChanged) checkBook() else look(reason) }.exceptionOrNull()
        if (failure != null) Timber.w("The contacts could not be looked at: ${failure.javaClass.simpleName}")
        if (reason == PhoneLookupReason.BookChanged) return
        mutableProgress.update {
            // It is a failure, not a round still on its way
            it.copy(isRunning = false, looks = it.looks + 1, said = if (failure == null) it.said else it.said ?: RoundSaid.Failed)
        }
    }

    private suspend fun checkBook() {
        if (checkMayRead()) matcher.refresh(PhoneLookupReason.BookChanged) else forgetWithoutPermission()
    }

    private suspend fun look(reason: PhoneLookupReason) {
        // Whoever added a number on another device sees it here at once; with one, a round reads what it needs itself
        if (!mayLookUp()) ownNumber.refresh()
        val mayRead = checkMayRead()
        if (mayLookUp() && mayRead) {
            round(reason)
        } else {
            // Without a number the store is emptied by whoever finds that out ([OwnPhoneNumber])
            forgetWithoutPermission()
            mutableProgress.update { it.copy(said = null) }
        }
    }

    private fun mayLookUp() = (ownNumber.state.value as? OwnPhoneNumberState.Known)?.mayLookUp == true

    private suspend fun checkMayRead(): Boolean = (phoneBook.canRead() && words.wereAccepted.first()).also { mayReadBook.value = it }

    private suspend fun round(reason: PhoneLookupReason) {
        val before = keptWord()
        // «The rest tomorrow» may be of a day that is over
        mutableProgress.update { it.copy(isRunning = true, said = if (it.said == RoundSaid.LeftOver) before else it.said) }
        val result = runCatchingExceptions { matcher.refresh(reason) }.getOrElse {
            Timber.w("The contacts could not be matched: ${it.javaClass.simpleName}")
            MatchRefresh.NotStored
        }
        val ended = (result as? MatchRefresh.Ended)?.result
        // The account may not look up any more: what is shown follows the number
        if (ended == PhoneLookupResult.NumberRequired || ended == PhoneLookupResult.Unavailable || ended == PhoneLookupResult.NotForThisAccount) {
            ownNumber.refresh()
        }
        // A round that asked nothing takes back nothing of what the last one said; but a failure was told, and the good word before it stands again
        val kept = if (ended == PhoneLookupResult.NothingToAsk) keptWord() ?: mutableProgress.value.said else null
        mutableProgress.update { it.copy(isRunning = false, said = kept ?: result.said) }
    }

    /** What the permission gave goes with it. A round without it sends nothing: it does with the store what Rust says of that. */
    private suspend fun forgetWithoutPermission() {
        if (phoneBook.canRead() || store.stored(sessionId).getOrNull()?.isEmpty == true) return
        runCatchingExceptions { matcher.refresh(PhoneLookupReason.BookChanged) }
            .onFailure { Timber.w("The matches could not be emptied: ${it.javaClass.simpleName}") }
    }
}
