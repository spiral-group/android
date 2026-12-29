/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.api

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import io.element.android.features.hometabs.api.HomeTabScope

/**
 * The «Contacts» side of the Calls tab (a chip beside the calls' own, each side with the whole screen), and its half of the search over both.
 * Contributed with `@ContributesIntoSet(SessionScope::class)`, one at most. While nothing is, the tab has no such chip, and nothing in it
 * leads here.
 */
@Stable
interface CallsContactsPart {
    /** Read while Contacts is shown or the search is open, once for both. */
    @Composable
    fun present(): CallsContacts
}

/** Contacts as they are now. */
@Stable
interface CallsContacts {
    /**
     * What is under the chips.
     *
     * @param scope the tab's: its routes, and its reselections, on which the list goes to its top.
     * @param contentPadding what a list adds to its content: the space of the floating bar, and the insets.
     * @param modifier the modifier of the content, which has the whole screen.
     */
    @Composable
    fun Content(scope: HomeTabScope, contentPadding: PaddingValues, modifier: Modifier)

    /**
     * Whoever answers to [query], trimmed: found on the phone, off the main thread. Null until something is known, and for no query. While the
     * next query is on its way this is still the last one's ([ContactsAnswer.query]).
     */
    @Composable
    fun rememberAnswer(query: String): ContactsAnswer?

    /** What a call to one of them puts over the tab, whichever of the two it was started from. Composed as long as Contacts is read. */
    @Composable
    fun Overlay(scope: HomeTabScope)
}

/** The people Contacts found. Neither they nor the query are in its `toString`. */
@Stable
interface ContactsAnswer {
    /** What it answers. */
    val query: String

    /** Who, by the keys of their rows. */
    val ids: List<String>

    /** Everybody was looked through: only then is nobody nobody. */
    val isWhole: Boolean

    /**
     * Their rows.
     *
     * @param scope the tab's, to open somebody.
     * @param isEnabled false while calls are being chosen: a tap beside a tick neither rings nor opens anybody. The buttons leave their room.
     * @param mayCall asked once a tap on a row's button: whether it calls, as the list may have moved under the finger.
     * @param mayCallByName the same for a call a screen reader chose by its name.
     */
    fun LazyListScope.rows(scope: HomeTabScope, isEnabled: Boolean, mayCall: () -> Boolean, mayCallByName: () -> Boolean)
}
