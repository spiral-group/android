/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl

import androidx.compose.runtime.Immutable
import io.element.android.features.callstab.api.CallsChip
import io.element.android.features.callstab.api.CallsContacts
import io.element.android.features.callstab.impl.list.CallRowState
import io.element.android.features.callstab.impl.search.CallsAnswer
import io.element.android.features.callstab.impl.search.CallsSearch
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFilter
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet

data class CallsTabState(
    /** Where the person is. */
    val chip: CallsChip,
    /** Contacts, while they are shown or searched. */
    val contacts: CallsContacts?,
    /** There is a Contacts side. */
    val hasContacts: Boolean,
    /** The search's field, while it is open. */
    val search: CallsSearch?,
    /** What the search has to show in place of either side. */
    val answer: CallsAnswer,
    val content: CallsContent,
    /** The one chosen, though its rows may still be on their way. */
    val filter: SpiralCallFilter,
    /** The title says «Connecting…» in place of «Calls», from Chats' source (SyncConnection). */
    val isConnecting: Boolean,
    /** The selected rows, by their [CallRowState.id]; empty when nothing is being selected. */
    val selected: ImmutableSet<EventId>,
    /** The calls in the selected rows, as the question before the deletion counts them. */
    val selectedCallCount: Int,
    /** The question before a deletion. */
    val deletion: CallsDeletion?,
    /** The device couldn't keep the deletion: nothing was deleted. */
    val hasDeleteFailed: Boolean,
    val eventSink: (CallsTabEvent) -> Unit,
) {
    val isSelecting: Boolean get() = selected.isNotEmpty()

    /** The selected rows' IDs are calls'. */
    override fun toString(): String = "CallsTabState($chip, $answer, $content, $filter, selected=${selected.size}, $deletion)"
}

@Immutable
sealed interface CallsContent {
    /** The first frames: nothing is known, and it won't be long. */
    data object Waiting : CallsContent

    data object Placeholders : CallsContent

    /** No rows, and what is known of why. */
    data class Empty(val reason: NoRows) : CallsContent

    /**
     * @property rows newest first, never none.
     * @property hasMore there are older calls, or there may be: they take their place under these once the person comes to the end.
     * @property isReading older calls are on their way now, which having more doesn't say: most of the time they wait for the person.
     */
    data class Rows(
        val rows: ImmutableList<CallRowState>,
        val hasMore: Boolean,
        val isReading: Boolean,
    ) : CallsContent
}

enum class NoRows {
    /** Everything was read, and there are no calls. */
    NoCalls,

    /** Everything was read, and none was missed; there may be others. */
    NoMissedCalls,

    /** There may be some this phone doesn't know of, or can't read: only what will be here is said. */
    NotKnown,
}

/** What would be deleted, as it was drawn when the question was asked: a call that joins a row since isn't in it. */
data class CallsDeletion(val callIds: ImmutableList<EventId>) {
    override fun toString(): String = "CallsDeletion(${callIds.size})"
}

sealed interface CallsTabEvent {
    data class Choose(val chip: CallsChip) : CallsTabEvent

    data object OpenSearch : CallsTabEvent
    data object ClearSearch : CallsTabEvent

    /** Back to where the search was opened from. */
    data object CloseSearch : CallsTabEvent

    /** The end of the list is near. */
    data object LoadMore : CallsTabEvent

    /** Selects [row], or takes it out of the selection. */
    data class ToggleSelection(val row: CallRowState) : CallsTabEvent
    data object EndSelection : CallsTabEvent

    data class AskToDelete(val row: CallRowState) : CallsTabEvent
    data object AskToDeleteSelected : CallsTabEvent
    data object ConfirmDeletion : CallsTabEvent
    data object DismissDeletion : CallsTabEvent
    data object DismissDeleteFailure : CallsTabEvent
}
