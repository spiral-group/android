/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.people

import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.user.MatrixUser
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.text.BreakIterator
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** The fewest characters searched for, not counting a leading `@` (iOS's `SearchScreenPeopleFinder.minimumQueryLength`). */
private const val MINIMUM_QUERY_LENGTH = 2

/** How long typing settles before the directory is asked. */
internal val PEOPLE_SEARCH_DEBOUNCE = 300.milliseconds

/** How long the chat results wait after typing (`GlobalSearchPresenter`): the people follow a space at the same moment. */
internal val CHAT_RESULTS_DEBOUNCE = 200.milliseconds

/** How long an answer may take, from the request, before its placeholder shows: Spiral's preloader's delay. */
internal val PEOPLE_PLACEHOLDER_DELAY = 250.milliseconds

/** The query to send to the directory for what was typed, or null when it is too short. */
internal fun directoryQuery(typed: String): String? {
    val query = typed.trim()
    return query.takeIf { characterCount(query.removePrefix("@")) >= MINIMUM_QUERY_LENGTH }
}

/** The characters a person sees, as Swift counts a `String`: «🇺🇦» or «é» written as e and its accent is one. */
private fun characterCount(text: String): Int {
    val characters = BreakIterator.getCharacterInstance().apply { setText(text) }
    var count = 0
    while (characters.next() != BreakIterator.DONE) count++
    return count
}

/** The people part of the search: the query they are searched for, the latest answer and whether a newer one is coming. */
internal data class ChatsPeople(
    /** The query sent to the directory; null while the typed one is too short to search for people. */
    val query: String? = null,
    /** The directory's latest answer. */
    val results: ImmutableList<MatrixUser> = persistentListOf(),
    /**
     * The text typed that [results] answer, spaces around it included: the chat results are matched on it as typed. An older
     * one while a newer query waits for its answer.
     */
    val resultsText: String? = null,
    val isLoading: Boolean = false,
    /** Whether the directory has answered since the query became long enough. Only the first answer gets a placeholder. */
    val hasAnswered: Boolean = false,
    /** A request for the first answer ran past [PEOPLE_PLACEHOLDER_DELAY]. Kept through newer queries until an answer. */
    val isPlaceholderDue: Boolean = false,
)

/**
 * Searches the directory for Chats' search query once typing settles, as iOS's `SearchScreenPeopleFinder` (1.0.5, Q15).
 * A newer query keeps the people shown until its answer replaces them, and an answer to an older one is dropped.
 */
internal class ChatsPeopleFinder(
    private val scope: CoroutineScope,
    private val directory: suspend (String) -> List<MatrixUser>,
    private val debounce: Duration = PEOPLE_SEARCH_DEBOUNCE,
    private val placeholderDelay: Duration = PEOPLE_PLACEHOLDER_DELAY,
) {
    private val state = MutableStateFlow(ChatsPeople())
    val people: StateFlow<ChatsPeople> = state.asStateFlow()

    private var searchJob: Job? = null

    /** What the field holds now; its spaces may differ from what the request under way was made for. */
    private var typedText = ""

    /** Searches for [typed] after the debounce; an empty or short query clears the people at once. */
    fun search(typed: String) {
        val query = directoryQuery(typed)
        typedText = typed
        if (query == state.value.query) {
            if (query != null && !state.value.isLoading) followSpaces()
            return
        }
        searchJob?.cancel()
        if (query == null) {
            state.value = ChatsPeople()
            return
        }
        state.update { it.copy(query = query, isLoading = true) }
        searchJob = scope.launch {
            delay(debounce)
            // The preloader's delay runs with the request, not with the typing: a quick answer shows nothing
            val placeholder = if (!state.value.hasAnswered && !state.value.isPlaceholderDue) {
                launch {
                    delay(placeholderDelay)
                    state.update { it.copy(isPlaceholderDue = true) }
                }
            } else {
                null
            }
            val answer = runCatchingExceptions { directory(query) }
            // A newer query cancelled this one: its answer is dropped, also when the request didn't stop for it
            ensureActive()
            placeholder?.cancel()
            state.value = ChatsPeople(
                query = query,
                resultsText = typedText,
                // Silent: the section goes, the chats stay
                results = answer.onFailure { Timber.i("People search failed; the section is left out") }.getOrDefault(emptyList()).toImmutableList(),
                hasAnswered = true,
            )
        }
    }

    /** Only a space was typed or deleted: the same people, but other chats match: together with the chat results. */
    private fun followSpaces() {
        searchJob?.cancel()
        searchJob = scope.launch {
            delay(CHAT_RESULTS_DEBOUNCE)
            state.update { it.copy(resultsText = typedText) }
        }
    }
}
