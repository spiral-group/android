/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleStartEffect
import io.element.android.features.callstab.api.CallsChip
import io.element.android.features.callstab.api.CallsContactsPart
import io.element.android.features.callstab.impl.list.CallHistoryModel
import io.element.android.features.callstab.impl.list.CallRowState
import io.element.android.features.callstab.impl.list.CallsList
import io.element.android.features.callstab.impl.search.CallsAnswer
import io.element.android.features.callstab.impl.search.CallsSearch
import io.element.android.features.callstab.impl.search.rememberAnswer
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallCoverage
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFilter
import io.element.android.libraries.spiralconnection.SyncConnection
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** Calls this device has are there sooner, and show no placeholder. */
internal val placeholderDelay = 300.milliseconds

/**
 * The tab, composed while it is selected and Home is on the screen: that is when its calls are seen, on their own side and in a search that has
 * letters. What is asked of them and which list is on the screen is [model]'s.
 */
class CallsTabPresenter(
    private val model: CallHistoryModel,
    private val search: CallsSearch,
    private val contactsPart: CallsContactsPart?,
    private val syncConnection: SyncConnection,
) : Presenter<CallsTabState> {
    @Composable
    override fun present(): CallsTabState {
        var isContactsChosen by rememberSaveable { mutableStateOf(false) }
        val isContactsShown = isContactsChosen && contactsPart != null
        // Before the tab is told to be visible, else calls nobody saw would count as seen
        DisposableEffect(model, isContactsShown) {
            model.setListShown(!isContactsShown)
            onDispose {}
        }
        // Started and not resumed: in a split screen, or under a permission's dialog, the list is seen
        LifecycleStartEffect(model) {
            model.setVisible(true)
            onStopOrDispose { model.setVisible(false) }
        }
        val isConnectingNow = remember { syncConnection.isConnectingNow() }
        val isConnecting by remember { syncConnection.isConnecting() }.collectAsState(initial = isConnectingNow)
        val filter by model.filter.collectAsState()
        val list by model.list.collectAsState()
        val hasDeleteFailed by model.hasDeleteFailed.collectAsState()

        var isPlaceholderDue by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(placeholderDelay)
            isPlaceholderDue = true
        }
        val content = list.toContent(isPlaceholderDue)

        val query = search.query
        val searched = query.takeIf { search.isOpen }
        DisposableEffect(model, searched) {
            model.search(searched)
            onDispose {}
        }
        val contacts = if (contactsPart != null && (isContactsChosen || search.isOpen)) contactsPart.present() else null
        val found by model.found.collectAsState()
        val answer = rememberAnswer(
            query = query,
            contacts = contacts?.rememberAnswer(query),
            hasContacts = contactsPart != null,
            found = found,
        )

        val rows by rememberUpdatedState(
            when (answer) {
                CallsAnswer.None -> (content as? CallsContent.Rows)?.rows.orEmpty()
                CallsAnswer.Pending -> emptyList()
                is CallsAnswer.Results -> answer.results.calls
            }
        )
        var chosen by remember { mutableStateOf<ImmutableSet<EventId>>(persistentSetOf()) }
        // A row that is gone, or that rings again, is out of the selection
        val selectedRows = rows.filter { it.id in chosen && it.canDelete }
        var deletion by remember { mutableStateOf<CallsDeletion?>(null) }

        fun handleEvent(event: CallsTabEvent) {
            when (event) {
                is CallsTabEvent.Choose -> {
                    chosen = persistentSetOf()
                    isContactsChosen = event.chip == CallsChip.Contacts
                    when (event.chip) {
                        CallsChip.All -> model.setFilter(SpiralCallFilter.All)
                        CallsChip.Missed -> model.setFilter(SpiralCallFilter.Missed)
                        CallsChip.Contacts -> Unit
                    }
                }
                CallsTabEvent.OpenSearch -> search.open()
                CallsTabEvent.ClearSearch -> search.clear()
                CallsTabEvent.CloseSearch -> {
                    chosen = persistentSetOf()
                    search.close()
                }
                CallsTabEvent.LoadMore -> model.loadMore()
                is CallsTabEvent.ToggleSelection -> if (event.row.canDelete) {
                    val current = rows.filter { it.id in chosen && it.canDelete }.map { it.id }.toSet()
                    val id = event.row.id
                    chosen = (if (id in current) current - id else current + id).toImmutableSet()
                }
                CallsTabEvent.EndSelection -> chosen = persistentSetOf()
                is CallsTabEvent.AskToDelete -> if (event.row.canDelete) deletion = deletionOf(listOf(event.row))
                CallsTabEvent.AskToDeleteSelected -> {
                    val current = rows.filter { it.id in chosen && it.canDelete }
                    if (current.isNotEmpty()) deletion = deletionOf(current)
                }
                CallsTabEvent.ConfirmDeletion -> {
                    deletion?.let { model.delete(it.callIds) }
                    deletion = null
                    chosen = persistentSetOf()
                }
                CallsTabEvent.DismissDeletion -> deletion = null
                CallsTabEvent.DismissDeleteFailure -> model.onDeleteFailureShown()
            }
        }

        return CallsTabState(
            chip = when {
                isContactsShown -> CallsChip.Contacts
                filter == SpiralCallFilter.Missed -> CallsChip.Missed
                else -> CallsChip.All
            },
            contacts = contacts,
            hasContacts = contactsPart != null,
            search = search.takeIf { it.isOpen },
            answer = answer,
            content = content,
            filter = filter,
            isConnecting = isConnecting,
            selected = selectedRows.map { it.id }.toImmutableSet(),
            selectedCallCount = selectedRows.sumOf { it.callIds.size },
            deletion = deletion,
            hasDeleteFailed = hasDeleteFailed,
            eventSink = ::handleEvent,
        )
    }

    private fun deletionOf(rows: List<CallRowState>) = CallsDeletion(rows.flatMap { it.callIds }.toImmutableList())
}

/**
 * What an empty list may say is Rust's coverage's to know: only everything read, with nothing unreadable, is «No calls yet». Rings whose keys
 * never came may leave it at that for good, so then it neither loads nor says that there are none.
 */
internal fun CallsList?.toContent(isPlaceholderDue: Boolean): CallsContent {
    val waiting = if (isPlaceholderDue) CallsContent.Placeholders else CallsContent.Waiting
    if (this == null) return waiting
    if (rows.isNotEmpty()) return CallsContent.Rows(rows, hasMore = hasMore, isReading = coverage == SpiralCallCoverage.Filling)
    return when (coverage) {
        SpiralCallCoverage.Loading,
        SpiralCallCoverage.Filling,
        SpiralCallCoverage.Resting -> waiting
        // The title says «Connecting…»
        SpiralCallCoverage.WaitingForNetwork -> CallsContent.Empty(NoRows.NotKnown)
        is SpiralCallCoverage.Complete -> CallsContent.Empty(
            when {
                unreadCalls > 0 -> NoRows.NotKnown
                filter == SpiralCallFilter.Missed -> NoRows.NoMissedCalls
                else -> NoRows.NoCalls
            }
        )
    }
}
