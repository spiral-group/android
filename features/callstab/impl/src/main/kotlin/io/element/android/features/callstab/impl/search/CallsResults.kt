/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.element.android.features.callstab.api.ContactsAnswer
import io.element.android.features.callstab.impl.list.CallRowState
import io.element.android.features.callstab.impl.list.CallsFound
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallCoverage
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** How long the last answer stays for the next one's other half, so that no group blinks at a letter: both are there within a frame or two. */
internal val answerWait = 100.milliseconds

/** Most answers are whole sooner, and show no spinner. */
internal val spinnerDelay = 250.milliseconds

/**
 * What the search found.
 *
 * @property query what all of it answers.
 * @property contacts whoever of Contacts answers; null while that isn't known.
 * @property calls the calls whose rows answer, newest first.
 * @property hasMore there are more of them, or there may be.
 * @property end what stands under both.
 */
@Immutable
data class CallsResults(
    val query: String,
    val contacts: ContactsAnswer?,
    val calls: ImmutableList<CallRowState>,
    val hasMore: Boolean,
    val end: ResultsEnd?,
) {
    /** Neither the query nor who was found. */
    override fun toString(): String = "CallsResults(contacts=${contacts?.ids?.size}, calls=${calls.size}, $hasMore, $end)"
}

enum class ResultsEnd {
    /** «Loading older calls…», and they are. */
    ReadingOlder,

    /** Nobody yet, and Contacts may still bring somebody: their first round is on its way. */
    LookingInContacts,

    /** The older ones wait for the network. That is no error, and never «No results». */
    Offline,

    /** Nobody answers, and everything was looked through. */
    NoResults,
}

/**
 * The two halves of an answer.
 *
 * @param query the letters, trimmed.
 * @param contacts null while they aren't known.
 * @param hasContacts whether there are Contacts at all.
 * @param found null while Rust hasn't answered.
 */
internal fun resultsOf(query: String, contacts: ContactsAnswer?, hasContacts: Boolean, found: CallsFound?): CallsResults {
    val calls = found?.list?.rows ?: persistentListOf()
    val isNobodyYet = calls.isEmpty() && contacts?.ids.isNullOrEmpty()
    val lookingInContacts = ResultsEnd.LookingInContacts.takeIf { isNobodyYet && hasContacts && contacts?.isWhole != true }
    return CallsResults(
        query = query,
        contacts = contacts,
        calls = calls,
        hasMore = found?.list?.hasMore == true,
        end = when (found?.list?.coverage) {
            SpiralCallCoverage.Filling -> ResultsEnd.ReadingOlder
            SpiralCallCoverage.WaitingForNetwork -> ResultsEnd.Offline
            // Rings that can't be read have no row in the list either: they don't keep the search from ending (agreed with iOS, 2026-12-24)
            is SpiralCallCoverage.Complete -> lookingInContacts ?: ResultsEnd.NoResults.takeIf { isNobodyYet }
            SpiralCallCoverage.Loading,
            SpiralCallCoverage.Resting,
            null -> lookingInContacts
        },
    )
}

/** What of the search is on the screen. */
@Immutable
sealed interface CallsAnswer {
    /** Nothing is typed, or the first answer is about to come: the tab as it was. */
    data object None : CallsAnswer

    /** The person came back to a search, and its answer is about to come: not the tab as it was, for a moment. */
    data object Pending : CallsAnswer

    data class Results(val results: CallsResults) : CallsAnswer
}

/**
 * The newest answer that is whole. An answer to other letters than [query] is none; the results before stay for [answerWait] at most, until
 * both halves answer this one, and then whichever is there shows. The spinner of [ResultsEnd.LookingInContacts] is in it after [spinnerDelay].
 */
@Composable
internal fun rememberAnswer(query: String, contacts: ContactsAnswer?, hasContacts: Boolean, found: CallsFound?): CallsAnswer {
    val last = remember { LastAnswer(if (query.isEmpty()) CallsAnswer.None else CallsAnswer.Pending) }
    var isLate by remember(query) { mutableStateOf(false) }
    LaunchedEffect(query) {
        delay(answerWait)
        isLate = true
    }
    val contactsNow = contacts?.takeIf { it.query == query }
    val foundNow = found?.takeIf { it.query == query }
    val isWhole = foundNow != null && (contactsNow != null || !hasContacts)
    val answer = when {
        query.isEmpty() -> CallsAnswer.None
        !isWhole && !isLate -> last.answer
        else -> CallsAnswer.Results(resultsOf(query, contactsNow, hasContacts, foundNow))
    }
    last.answer = answer
    return answer.withSpinnerInTime()
}

/** A spinner that follows «Loading older calls…» was waited for already: it comes at once, as its place would be empty for a moment else. */
@Composable
private fun CallsAnswer.withSpinnerInTime(): CallsAnswer {
    val end = (this as? CallsAnswer.Results)?.results?.end
    val isLooking = end == ResultsEnd.LookingInContacts || end == ResultsEnd.ReadingOlder
    var isDue by remember(isLooking) { mutableStateOf(false) }
    LaunchedEffect(isLooking) {
        delay(spinnerDelay)
        isDue = true
    }
    return if (this is CallsAnswer.Results && end == ResultsEnd.LookingInContacts && !isDue) CallsAnswer.Results(results.copy(end = null)) else this
}

/** Not a state: only the next query asks. */
private class LastAnswer(var answer: CallsAnswer)
