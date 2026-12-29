/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.list

import androidx.annotation.MainThread
import io.element.android.features.lockscreen.api.LockScreenLockState
import io.element.android.features.lockscreen.api.LockScreenService
import io.element.android.libraries.androidutils.system.DateTimeObserver
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.dateformatter.api.DateFormatter
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallCoverage
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFilter
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistory
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistoryState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistorySubscription
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds

/** How long the rows wait for the room list, whose pictures and titles would else come in a moment after them. */
private val roomListWait = 500.milliseconds

/** What the list shows, whole: Rust's state with its rows drawn. */
data class CallsList(
    /** What Rust left these rows by. The one just chosen may still be on its way ([CallHistoryModel.filter]). */
    val filter: SpiralCallFilter,
    val rows: ImmutableList<CallRowState>,
    val hasMore: Boolean,
    val coverage: SpiralCallCoverage,
    val unreadCalls: Int,
)

/** What Rust found for [query]. */
data class CallsFound(val query: String, val list: CallsList) {
    override fun toString(): String = "CallsFound($list)"
}

/**
 * This Home's list of calls, and the list of a search over them: the one place that knows what is asked of the calls, and which list is on the
 * screen. The first is asked for when the tab opens and goes on until Home ends or the filter changes, so that its rows are current when the
 * person comes back: who can't be called any more isn't. Whether one is on the screen is another matter ([setVisible]).
 * A search is a second list, with every call whatever the filter: one for the whole search, asked anew at each letter. The first stays as it
 * is under it, so that it comes back at its place. Every answer is Rust's, the names too; the pictures are the app's.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@MainThread
class CallHistoryModel(
    private val homeScope: CoroutineScope,
    private val history: SpiralCallHistory,
    private val names: CallNames,
    private val dateFormatter: DateFormatter,
    private val dateTimeObserver: DateTimeObserver,
    private val dispatchers: CoroutineDispatchers,
    private val lockScreenService: LockScreenService,
    /** The list changed: what the app keeps of a call may be of one deleted meanwhile, on any device. */
    private val onListChanged: suspend () -> Unit,
) {
    private class Query(val list: SpiralCallHistorySubscription, val text: String)

    private class Subscribed(val filter: SpiralCallFilter, val subscription: SpiralCallHistorySubscription)

    private val subscribed = MutableStateFlow<Subscribed?>(null)
    private val searched = MutableStateFlow<SpiralCallHistorySubscription?>(null)
    private var isVisible = false
    private var isListShown = true

    /** What is searched for now; empty while nothing is, though the search is open. */
    private var query = ""

    /** The next one for the search's list. Not equal to one before, so that none is taken for it. */
    private val queries = MutableStateFlow<Query?>(null)

    /** The search's list has a query: without one it is every call, and nothing to put on the screen. */
    private var isSearchReady = false

    /** The one of the two lists that the person sees. */
    private var onScreen: SpiralCallHistorySubscription? = null

    private val _filter = MutableStateFlow(SpiralCallFilter.All)
    val filter: StateFlow<SpiralCallFilter> = _filter.asStateFlow()

    private val _hasDeleteFailed = MutableStateFlow(false)

    /** The device couldn't keep a deletion, so nothing was deleted; until [onDeleteFailureShown]. */
    val hasDeleteFailed: StateFlow<Boolean> = _hasDeleteFailed.asStateFlow()

    /** Null until Rust's first answer. Another filter's rows stay until its own are there. */
    val list: StateFlow<CallsList?> = subscribed
        .flatMapLatest { current ->
            current?.subscription?.state?.filterNotNull()?.drawn()?.map { (state, rows) -> state.toList(current.filter, rows) }
            ?: emptyFlow()
        }
        .flowOn(dispatchers.computation)
        .stateIn(homeScope, SharingStarted.Eagerly, null)

    /** What answers a search; whether to the letters typed now, its query says. Null until the first answer, and without a search. */
    val found: StateFlow<CallsFound?> = searched
        .flatMapLatest { list ->
            // Until it has its first query it is every call
            list?.state?.filterNotNull()?.filter { it.query.isNotEmpty() }?.drawn()
                ?.map { (state, rows) -> CallsFound(state.query, state.toList(SpiralCallFilter.All, rows)) }
                ?: flowOf(null)
        }
        .flowOn(dispatchers.computation)
        .stateIn(homeScope, SharingStarted.Eagerly, null)

    init {
        homeScope.launch {
            // One after another and only the newest: Rust makes the list anew where it is asked, so not on the main thread
            queries.filterNotNull().collect { next ->
                withContext(dispatchers.computation) { next.list.setQuery(next.text) }
                if (searched.value === next.list) {
                    isSearchReady = true
                    updateOnScreen()
                }
            }
        }
    }

    init {
        // At once, so that it can't end before it began
        homeScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                combine(lockScreenService.isLockStateKnown, lockScreenService.lockState) { _, _ -> }.collect { updateOnScreen() }
            } finally {
                close()
            }
        }
    }

    init {
        homeScope.launch {
            // One after another: the changes that come meanwhile are one
            subscribed.flatMapLatest { it?.subscription?.state?.filterNotNull() ?: emptyFlow() }.conflate().collect { onListChanged() }
        }
    }

    /** The tab is in front, or isn't any more. The first time it is, the list is asked for. */
    fun setVisible(isVisible: Boolean) {
        this.isVisible = isVisible
        if (isVisible && subscribed.value == null) subscribe(_filter.value)
        updateOnScreen()
    }

    /** The tab shows the calls' side, or Contacts. */
    fun setListShown(isShown: Boolean) {
        isListShown = isShown
        updateOnScreen()
    }

    /**
     * The search is open, with [query] in it, trimmed; empty, the tab is as it was. Null: there is none, and nothing of it is kept. Its list is
     * asked for with the first letter.
     */
    fun search(query: String?) {
        if (query == null) {
            val list = searched.value
            this.query = ""
            searched.value = null
            queries.value = null
            isSearchReady = false
            updateOnScreen()
            list?.close()
            return
        }
        if (query == this.query) return
        this.query = query
        if (query.isNotEmpty()) {
            // Home ended: nobody would close it
            if (!homeScope.isActive) return
            val list = searched.value ?: history.subscribe(SpiralCallFilter.All).also { searched.value = it }
            queries.value = Query(list, query)
        } else {
            isSearchReady = false
        }
        updateOnScreen()
    }

    /**
     * Whether the person sees a list, which marks its missed calls seen on all their devices: the tab is in front and the app is known to
     * be unlocked. The PIN's screen comes only after the tab is started, so it is asked here and not waited for.
     */
    private fun updateOnScreen() {
        // In this order: what is known is written after the state itself
        val isUnlocked = lockScreenService.isLockStateKnown.value && lockScreenService.lockState.value == LockScreenLockState.Unlocked
        val next = when {
            !isVisible || !isUnlocked -> null
            query.isNotEmpty() && isSearchReady -> searched.value
            // The search opened from Contacts shows no call yet, and none is seen
            isListShown -> subscribed.value?.subscription
            else -> null
        }
        val previous = onScreen
        if (next === previous) return
        // The new one is on the screen before the old one goes, so that at no moment is none
        next?.setOnScreen(true)
        previous?.setOnScreen(false)
        onScreen = next
    }

    private fun close() {
        subscribed.value?.subscription?.close()
        subscribed.value = null
        searched.value?.close()
        searched.value = null
        onScreen = null
    }

    fun setFilter(filter: SpiralCallFilter) {
        if (filter == _filter.value) return
        _filter.value = filter
        if (subscribed.value != null) subscribe(filter)
    }

    /** Of the list on the screen: of the calls that were found, during a search. */
    fun loadMore() {
        (if (query.isEmpty()) subscribed.value?.subscription else searched.value)?.loadMore()
    }

    /** In Home's scope: leaving the tab doesn't stop a deletion half way. The rows go when Rust's next list hasn't them. */
    fun delete(callIds: List<EventId>) {
        homeScope.launch {
            history.delete(callIds).onFailure {
                Timber.w("Calls couldn't be deleted from the history: %s", it.javaClass.simpleName)
                _hasDeleteFailed.value = true
            }
        }
    }

    fun onDeleteFailureShown() {
        _hasDeleteFailed.value = false
    }

    private fun subscribe(filter: SpiralCallFilter) {
        // Home ended, by a sign-out for one, under a screen that is still there: nobody would close the list
        if (!homeScope.isActive) return
        val previous = subscribed.value?.subscription
        val next = history.subscribe(filter)
        if (previous != null && onScreen === previous) {
            next.setOnScreen(true)
            onScreen = next
        }
        subscribed.value = Subscribed(filter, next)
        previous?.close()
    }

    /** The rows with their pictures, again when one more is read, and when a chat's look, the day or the time zone changes. */
    private fun Flow<SpiralCallHistoryState>.drawn(): Flow<Pair<SpiralCallHistoryState, ImmutableList<CallRowState>>> = combine(
        this,
        chats(),
        dateTimeObserver.changes.map { }.onStart { emit(Unit) },
    ) { state, chats, _ -> state to chats }
        .transformLatest { (state, chats) ->
            emit(state to state.toRows(chats))
            val shown = state.rows.map { it.calls.first() }
            if (!names.areKnown(shown, chats)) {
                names.read(shown, chats)
                emit(state to state.toRows(chats))
            }
        }

    /** The room list is there before the tab is; should it not be, the rows don't wait for it for long. */
    private fun chats(): Flow<Map<RoomId, ChatLook>> = flow {
        if (withTimeoutOrNull(roomListWait) { names.chats.first() } == null) emit(emptyMap())
        emitAll(names.chats)
    }

    private fun SpiralCallHistoryState.toRows(chats: Map<RoomId, ChatLook>): ImmutableList<CallRowState> =
        rows.map { it.toState(chats, names, dateFormatter) }.toImmutableList()

    private fun SpiralCallHistoryState.toList(filter: SpiralCallFilter, rows: ImmutableList<CallRowState>) = CallsList(
        filter = filter,
        rows = rows,
        hasMore = hasMore,
        coverage = coverage,
        unreadCalls = unreadCalls,
    )
}
