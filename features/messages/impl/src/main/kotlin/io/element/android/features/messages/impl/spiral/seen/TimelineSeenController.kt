/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.seen

import io.element.android.features.messages.impl.timeline.TimelineController
import io.element.android.features.messages.impl.timeline.factories.latestEventId
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralToolRowContent
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemReadMarkerModel
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomLeaveWork
import io.element.android.libraries.matrix.api.timeline.ReceiptType
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.preferences.api.store.SessionPreferencesStore
import io.element.android.libraries.spiral.timeline.SeenMoment
import io.element.android.libraries.spiral.timeline.SeenRow
import io.element.android.libraries.spiral.timeline.SeenRows
import io.element.android.services.appnavstate.api.AppForegroundStateService
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.IdentityHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A step of the rows' build that may move "New" (W3 § 2.2(5)). */
fun interface TimelineSeenPass {
    /**
     * @param rows newest first, as upstream's.
     * @param isLive whether they are the live timeline's rather than a detached one's.
     * @param latestEventId the newest event of the items they were built from, rows or not.
     */
    suspend fun process(rows: List<TimelineItem>, isLive: Boolean, latestEventId: String?): List<TimelineItem>
}

/**
 * "New", the receipts and where the room's live timeline opens (W3 § 3). Owned by the timeline presenter's instance, so that it outlives
 * the composition while another screen covers the chat; it ends with the chat's node, by [stop]. Threads, pinned and media timelines don't
 * have it: [isTracking] is false and they keep upstream's receipts.
 *
 * State is guarded by one lock, held only for what doesn't suspend; the rows' build takes it inside the items factory's own, and [repass]
 * is always called outside it. What goes to the server runs in order on one coroutine, so that a row on screen, leaving and a retry never
 * interleave.
 */
class TimelineSeenController(
    private val room: JoinedRoom,
    timelineController: TimelineController,
    private val sessionPreferencesStore: SessionPreferencesStore,
    private val foreground: AppForegroundStateService,
    private val roomLeaveWork: RoomLeaveWork,
    private val clock: SystemClock,
    sessionCoroutineScope: CoroutineScope,
    /** Builds the last rows again, without new ones from the SDK. */
    private val repass: suspend () -> Unit,
    private val timing: Timing = Timing(),
) : TimelineSeenPass {
    /** The opening's waits (W3 § 3.7). */
    data class Timing(
        val loaderDelay: Duration = 500.milliseconds,
        val loadingLimit: Duration = 4.seconds,
        val pageSize: Int = 100,
        val pages: Int = 5,
        /** How long a page waits for the build it brings. */
        val pageBuildWait: Duration = 1.seconds,
        /** How long the opening waits to learn when m.fully_read's event was sent; then it counts as failed. */
        val lookupLimit: Duration = 2.seconds,
        /** How long the chat has to be in front for what the timeline doesn't show to count as watched. */
        val watchedAfter: Duration = 1.seconds,
        /** How long a message's item may come after the SDK's latest event tells of it. */
        val itemWait: Duration = 500.milliseconds,
    )

    val isTracking: Boolean = timelineController.mainTimelineMode() == Timeline.Mode.Live

    private val mutableState = MutableStateFlow(aSeenState(isTracking = isTracking))
    val state: StateFlow<SeenState> = mutableState.asStateFlow()

    // Completed at once when not tracking, and at stop() otherwise, so that it doesn't stay a child of the session's for good
    private val scopeJob = SupervisorJob(sessionCoroutineScope.coroutineContext[Job]).apply { if (!isTracking) complete() }
    private val scope = CoroutineScope(sessionCoroutineScope.coroutineContext + scopeJob)
    private val lock = Any()
    private val intents = Channel<Intent>(Channel.UNLIMITED)
    private val seenRows = SeenRows(room.sessionId.value)
    private val builds = MutableStateFlow(0)

    // The moment (W3 § 3.2, § 3.3)
    private var isAtEnd = true
    private var isNodeResumed = false
    private var cameBackAt = clock.epochMillis()
    private var isLive = true
    private var lastBuildWasLive = true

    /** The newest event, rows or not, of the items the rows were last built from; builds stop while another screen covers the chat. */
    private var builtLatestEventId: String? = null

    /** The SDK's latest event when the chat last stopped being in front after a stay: what came by then was watched. */
    private var latestWhenPaused: Deferred<String?>? = null

    // Where m.fully_read stands (W3 § 3.5). The live timeline gives it as soon as it is collected; until then nothing is decided or sent
    // that depends on it
    private var isFullyReadKnown = false
    private var fullyReadEventId: String? = null
    private var fullyReadDate: Long? = null
    private var hasLookupFailed = false
    private var lookupEventId: String? = null
    private var isLookupRunning = false
    private var isFullyReadWithoutRow = false
    private var hasReachedStart = false

    // What may be passed (W3 § 3.1)
    private var opensWithUnread = room.info().numUnreadMessages > 0
    private var mayPassUnloadedRows = false
    private var hasGivenUpLoadingRows = false
    private var markerId: UniqueId? = null
    private var focusedEventId: EventId? = null
    private var hasFocusAppeared = false
    private var isMarkerOnScreenOrBelow = false

    // Receipts (W3 § 3.6)
    private var readReceiptEventId: String? = null
    private var fullyReadRequestEventId: String? = null
    private var hasStopped = false
    private var openingJob: Job? = null
    private val listeners = mutableListOf<Job>()

    /** Null when not tracking: a thread's controller has nothing to do, and nobody stops it. */
    private val worker: Job?

    /** Whether anything of it still runs in the session's scope. */
    internal val isRunning: Boolean get() = scopeJob.isActive

    private sealed interface Intent {
        data class OnScreen(val rows: VisibleRows) : Intent
        data object EndVisit : Intent
        data object Leave : Intent
    }

    init {
        worker = if (isTracking) {
            scope.launch {
                for (intent in intents) {
                    when (intent) {
                        is Intent.OnScreen -> onScreen(intent.rows)
                        Intent.EndVisit -> endVisit()
                        Intent.Leave -> leave()
                    }
                }
            }.also {
                listen(timelineController)
                // From the start: the room's flow is destroyed before the chat's node is (Appyx runs the parent's observers first), so
                // the room must already know what to wait for when the chat stops
                roomLeaveWork.register(room, it)
            }
        } else {
            null
        }
    }

    private fun listen(timelineController: TimelineController) {
        // Going to the background ends the visit; coming back starts the next one. Never the node's own stop: another screen over the
        // chat stops it, and doesn't end a visit.
        listeners += foreground.isInForeground.drop(1).distinctUntilChanged().onEach { isInForeground ->
            if (isInForeground) synchronized(lock) { cameBackAt = clock.epochMillis() } else intents.trySend(Intent.EndVisit)
        }.launchIn(scope)
        // A new m.fully_read starts over, its date and failure unknown
        listeners += room.liveTimeline.fullyReadEventIdFlow.map { it?.value }.distinctUntilChanged().onEach { eventId ->
            synchronized(lock) {
                isFullyReadKnown = true
                fullyReadEventId = eventId
                fullyReadDate = null
                hasLookupFailed = false
                lookupEventId = null
                isLookupRunning = false
            }
            repass()
        }.launchIn(scope)
        listeners += timelineController.isLive().distinctUntilChanged().onEach { live ->
            synchronized(lock) {
                // Back to the live timeline from a detached one: the focused event's highlight goes
                if (live && !isLive) clearFocus()
                isLive = live
            }
            mutableState.update { it.copy(hasNewBelow = false) }
        }.launchIn(scope)
        // At the timeline's start a lookup that came back decides what lies above
        listeners += room.liveTimeline.backwardPaginationStatus.map { !it.hasMoreToLoad }.distinctUntilChanged().onEach { isAtStart ->
            val isDecided = synchronized(lock) {
                hasReachedStart = isAtStart
                isAtStart && (fullyReadDate != null || hasLookupFailed)
            }
            if (isDecided) repass()
        }.launchIn(scope)
    }

    // The rows

    override suspend fun process(rows: List<TimelineItem>, isLive: Boolean, latestEventId: String?): List<TimelineItem> {
        if (!isTracking) return rows
        val isSwitching = isLive && !lastBuildWasLive
        lastBuildWasLive = isLive
        // A detached timeline keeps the SDK's marker; the way back to the live one is a switch
        if (!isLive) return rows
        var lookUp: String? = null
        val placed = synchronized(lock) {
            val items = SeenItems.of(rows, room.sessionId.value)
            val moment = SeenMoment(isAtEnd = isAtEnd, isWatching = isWatching(), cameBackAt = cameBackAt, isNewShowing = isNewShowing())
            val arrivals = seenRows.noteBuild(items.rows, moment, isSwitching)
            // Learnt with the rows, under the same lock: never ahead of them
            builtLatestEventId = latestEventId
            if (arrivals.hasOwnRow) allowPassingUnloadedRows()
            if (arrivals.isTimelineReplaced) {
                mayPassUnloadedRows = false
                opensWithUnread = true
                hasGivenUpLoadingRows = false
            }
            if (arrivals.hasRowFromOthers && !isAtEnd) mutableState.update { it.copy(hasNewBelow = true) }
            lookUp = updateFullyReadLocation()
            val placed = items.placed(seenRows.placeMarker(items.items, rowLessSentAt = fullyReadDate.takeIf { isFullyReadWithoutRow }))
            val previousMarkerId = markerId
            markerId = placed.firstOrNull { it.isMarker() }?.identifier()
            updateOpening()
            // Back at the end as it was left, with rows that came meanwhile: it opens again at them (W3 § 3.2)
            val missed = arrivals.firstRowMissedAtEnd
            if (missed != null && !arrivals.hasOwnRow && state.value.opening == SeenOpening.Settled) {
                val atRow = if (moment.isNewShowing) UniqueId(missed) else markerId.takeIf { previousMarkerId == null } ?: UniqueId(missed)
                setOpening(SeenOpening.AtRow(atRow))
            }
            placed
        }
        builds.update { it + 1 }
        lookUp?.let(::lookUpFullyRead)
        return placed
    }

    private fun isWatching() = isAtEnd && isNodeResumed && foreground.isInForeground.value

    private fun isNewShowing() = markerId != null || isUnreadAboveRows()

    private fun isMarkerAboveRows(): Boolean {
        if (!isFullyReadKnown) return true
        val eventId = fullyReadEventId ?: return false
        return !isFullyReadWithoutRow && seenRows.hasRows && !seenRows.hasRow(eventId)
    }

    /** Rows that were never on screen lie above the loaded ones; neither receipt may pass them. */
    private fun isUnreadAboveRows() = opensWithUnread && isMarkerAboveRows()

    /** A push or a link landed below "New", and what lies between wasn't read. */
    private fun isFocusAheadOfUnread() = focusedEventId != null && markerId != null && !isMarkerOnScreenOrBelow

    /** m.fully_read stands on an event with no row, isn't placed by its date, and nothing allows passing what may lie above. */
    private fun isFullyReadHeld(): Boolean {
        if (!isFullyReadKnown) return true
        val eventId = fullyReadEventId ?: return false
        return !isFullyReadWithoutRow && !mayPassUnloadedRows && seenRows.hasRows && !seenRows.hasRow(eventId)
    }

    private fun allowPassingUnloadedRows() {
        opensWithUnread = false
        mayPassUnloadedRows = true
    }

    /** Whether m.fully_read is on an event with no row, as far as is known. The event to look up, if one is to be. */
    private fun updateFullyReadLocation(): String? {
        val eventId = fullyReadEventId
        if (eventId == null || !seenRows.hasRows || seenRows.hasRow(eventId)) {
            isFullyReadWithoutRow = false
            return null
        }
        val date = fullyReadDate
        if (date != null) {
            isFullyReadWithoutRow = seenRows.isAmongRows(date, hasReachedStart)
            return null
        }
        isFullyReadWithoutRow = hasReachedStart && hasLookupFailed
        if (eventId == lookupEventId) return null
        lookupEventId = eventId
        isLookupRunning = true
        return eventId
    }

    private fun lookUpFullyRead(eventId: String) {
        // A slow network: the opening stops waiting and goes on as with a failed lookup, above the rows, the side that passes nothing.
        // The answer still counts when it comes.
        val timer = scope.launch {
            delay(timing.lookupLimit)
            synchronized(lock) {
                if (lookupEventId != eventId || !isLookupRunning) return@launch
                hasLookupFailed = true
                isLookupRunning = false
            }
            repass()
        }
        scope.launch {
            val result = room.eventTimestamp(EventId(eventId))
            timer.cancel()
            synchronized(lock) {
                // An older lookup, for an m.fully_read since replaced, changes nothing
                if (lookupEventId != eventId) return@launch
                val date = result.getOrNull()
                if (date != null) {
                    fullyReadDate = date
                    hasLookupFailed = false
                } else {
                    hasLookupFailed = true
                }
                isLookupRunning = false
            }
            repass()
        }
    }

    // The opening (W3 § 3.7)

    private fun updateOpening() {
        when (state.value.opening) {
            SeenOpening.Undecided -> if (seenRows.hasRows && !isLookupRunning && isFullyReadKnown) decideOpening()
            SeenOpening.LoadingRows -> decideOpening()
            SeenOpening.Abandoned, is SeenOpening.AtRow, SeenOpening.Settled -> Unit
        }
    }

    private fun decideOpening() {
        val marker = markerId
        when {
            // A link or a push asked for its own row first
            focusedEventId != null -> setOpening(SeenOpening.Settled)
            marker != null -> setOpening(SeenOpening.AtRow(marker))
            isUnreadAboveRows() -> startLoadingRows()
            else -> setOpening(SeenOpening.Settled)
        }
    }

    private fun startLoadingRows() {
        if (state.value.opening == SeenOpening.LoadingRows) return
        setOpening(SeenOpening.LoadingRows)
        openingJob = scope.launch {
            launch {
                delay(timing.loaderDelay)
                mutableState.update { it.copy(isLoaderShown = true) }
                delay(timing.loadingLimit)
                giveUpLoadingRows()
            }
            repeat(timing.pages) {
                val before = builds.value
                val result = room.liveTimeline.paginate(Timeline.PaginationDirection.BACKWARDS, timing.pageSize)
                if (result.isFailure || result.getOrNull() == true) {
                    // Reaching the start decides what lies above, by the build it brings; a failure decides now
                    if (result.isFailure) giveUpLoadingRows()
                    return@launch
                }
                withTimeoutOrNull(timing.pageBuildWait) { builds.first { it > before } }
                if (state.value.opening != SeenOpening.LoadingRows) return@launch
            }
            giveUpLoadingRows()
        }
    }

    /** It opens at the end; the newest row there reads it. A failure here shows nothing. */
    private fun giveUpLoadingRows() {
        synchronized(lock) {
            if (state.value.opening != SeenOpening.LoadingRows) return
            Timber.i("Opening ${room.roomId} at the end: the first unread wasn't reached")
            hasGivenUpLoadingRows = true
            setOpening(SeenOpening.Settled)
        }
    }

    private fun setOpening(opening: SeenOpening) {
        if (opening !is SeenOpening.LoadingRows) {
            openingJob?.cancel()
            openingJob = null
        }
        mutableState.update { it.copy(opening = opening, isLoaderShown = it.isLoaderShown && opening is SeenOpening.LoadingRows) }
    }

    /** The list stands with the opening's row at its top, or at the end when that row was wholly on screen there. */
    fun onOpeningPlaced(isAwayFromEnd: Boolean) {
        mutableState.update { state ->
            if (state.opening !is SeenOpening.AtRow) return
            state.copy(opening = SeenOpening.Settled, hasNewBelow = state.hasNewBelow || isAwayFromEnd)
        }
    }

    // The moment, from the screen

    fun onAtEnd(isAtEnd: Boolean) {
        synchronized(lock) { this.isAtEnd = isAtEnd }
        if (isAtEnd) mutableState.update { it.copy(hasNewBelow = false) }
    }

    fun onNodeResumed() {
        synchronized(lock) {
            isNodeResumed = true
            cameBackAt = clock.epochMillis()
        }
    }

    fun onNodePaused() {
        if (!isTracking) return
        synchronized(lock) {
            // A link to another chat brings this one in front for a moment, on its way there: nobody watched it
            if (hasStayedInFront()) latestWhenPaused = scope.async { sdkLatestEventId() }
            isNodeResumed = false
        }
    }

    /** A push, a link or a tap on a quote: it comes first and settles the opening. */
    fun onFocusRequested(eventId: EventId) {
        if (!isTracking) return
        synchronized(lock) {
            focusedEventId = eventId
            hasFocusAppeared = false
            // Before any row it only waits: the rows' opening goes by it
            if (state.value.opening.let { it is SeenOpening.LoadingRows || it is SeenOpening.AtRow }) setOpening(SeenOpening.Settled)
        }
    }

    fun onFocusCleared() {
        synchronized(lock) { clearFocus() }
    }

    /**
     * The focused event was found in the rows. From then on a scroll of the person's lets it go, even when it interrupted the scroll to it:
     * the event's own appearance can't be waited for.
     */
    fun onFocusFound() {
        synchronized(lock) { if (focusedEventId != null) hasFocusAppeared = true }
    }

    /**
     * The person moves the list. Away from a focused event that has appeared, it no longer holds the receipts back: a loaded event
     * stays in the live timeline, so nothing else would end it before the chat is left (iOS `didScrollAwayFromFocussedItem`).
     */
    fun onMoved() {
        synchronized(lock) { if (hasFocusAppeared) clearFocus() }
    }

    private fun clearFocus() {
        focusedEventId = null
        hasFocusAppeared = false
    }

    /** Whether a back-pagination must wait: the opening loads its own pages, and the loader row mustn't add more. */
    fun holdsBackPagination(): Boolean = isTracking && state.value.opening.let { it is SeenOpening.LoadingRows || it is SeenOpening.AtRow }

    fun onVisible(rows: VisibleRows) {
        if (isTracking) intents.trySend(Intent.OnScreen(rows))
    }

    // Receipts (W3 § 3.6)

    /** In the live timeline, opened, in front, not left. */
    private fun isReading() = !hasStopped && isLive && state.value.opening == SeenOpening.Settled && foreground.isInForeground.value

    private suspend fun onScreen(visible: VisibleRows) {
        val read = synchronized(lock) {
            isMarkerOnScreenOrBelow = visible.isMarkerOnScreenOrBelow
            if (!isReading()) return
            val rowId = visible.newestRowId?.value ?: return
            if (hasGivenUpLoadingRows && seenRows.isNewestRow(rowId)) allowPassingUnloadedRows()
            if (isUnreadAboveRows() || isFocusAheadOfUnread()) return
            seenRows.noteOnScreen(rowId)
            seenRows.serverRowAtOrBefore(rowId)
        }
        read?.let { sendReadReceipt(it) }
        moveFullyReadIfNeeded()
    }

    /** At the end with nothing marked "New", the SDK's marker comes along, so that a row arriving later finds it in the right place. */
    private suspend fun moveFullyReadIfNeeded() {
        val target = synchronized(lock) {
            val mayMove = isReading() && isAtEnd && !isNewShowing()
            if (!mayMove || isFullyReadHeld()) return
            val target = seenRows.fullyReadTarget(fullyReadEventId, fullyReadDate) ?: return
            if (target == fullyReadRequestEventId) return
            fullyReadRequestEventId = target
            target
        }
        room.liveTimeline.sendReadReceipt(EventId(target), ReceiptType.FULLY_READ)
            .onFailure { Timber.w(it, "Failed to move the fully read marker of ${room.roomId}") }
    }

    /**
     * The read receipt for [row]: of the whole timeline when it is the newest row (hidden events after it included: a game's move may
     * carry a mention), else for it. Private when sharing presence is off.
     */
    private suspend fun sendReadReceipt(row: SeenRow) {
        val eventId = row.eventId ?: return
        val readsToTheEnd = readsToTheEnd(row)
        if (!readsToTheEnd && eventId == readReceiptEventId) return
        readReceiptEventId = eventId
        val type = if (sessionPreferencesStore.isSendPublicReadReceiptsEnabled().first()) ReceiptType.READ else ReceiptType.READ_PRIVATE
        val result = if (readsToTheEnd) room.liveTimeline.markAsRead(type) else room.liveTimeline.sendReadReceipt(EventId(eventId), type)
        result.onFailure { Timber.w(it, "Failed to send a read receipt in ${room.roomId}") }
    }

    /**
     * `markAsRead` receipts the SDK's latest event, whatever came after the last build: only when [row] is the newest row and the
     * timeline has no newer item than that build, which stops while the chat is covered (iOS `readsToTheEnd` checks the current items
     * too). An event with no item, a game's move, is only in the SDK's latest: it is read when it was watched. A message looks
     * the same until its item comes, hence the wait.
     */
    private suspend fun readsToTheEnd(row: SeenRow): Boolean {
        val built = synchronized(lock) { builtLatestEventId.takeIf { seenRows.isNewestRow(row.id) } } ?: return false
        if (!isNewestItem(built)) return false
        val latest = sdkLatestEventId() ?: return false
        if (latest == built) return true
        if (!wasWatched(latest)) return false
        delay(timing.itemWait)
        return isNewestItem(built) && sdkLatestEventId() == latest
    }

    // Current under another screen too: the room itself follows its live timeline for the members' changes
    private suspend fun isNewestItem(eventId: String) = room.liveTimeline.timelineItems.first().latestEventId() == eventId

    /** Whether the chat was in front, for longer than a moment, when [latest] was the SDK's latest event. */
    private suspend fun wasWatched(latest: String): Boolean {
        val whenPaused = synchronized(lock) {
            if (hasStayedInFront()) return true
            latestWhenPaused
        }
        return latest == whenPaused?.await()
    }

    private fun hasStayedInFront() = isNodeResumed && clock.epochMillis() - cameBackAt >= timing.watchedAfter.inWholeMilliseconds

    private suspend fun sdkLatestEventId(): String? = room.liveTimeline.getLatestEventId().getOrNull()?.value

    /** What was seen goes with leaving and with the end of a visit: by event, never "the latest", and nothing when nothing new was seen. */
    private suspend fun markSeenRowsAsRead() {
        var isLiveNow = false
        var fullyRead: String? = null
        val seen = synchronized(lock) {
            val seen = seenRows.newestSeenRow ?: return
            isLiveNow = isLive
            fullyRead = if (isFullyReadHeld()) null else seenRows.fullyReadTarget(fullyReadEventId, fullyReadDate)
            fullyRead?.let { fullyReadRequestEventId = it }
            seen
        }
        if (isLiveNow) sendReadReceipt(seen)
        val target = fullyRead ?: return
        // The one request that ends a visit: a failed one is tried once more
        if (room.liveTimeline.sendReadReceipt(EventId(target), ReceiptType.FULLY_READ).isFailure) {
            room.liveTimeline.sendReadReceipt(EventId(target), ReceiptType.FULLY_READ)
                .onFailure { Timber.w(it, "Failed to move the fully read marker of ${room.roomId} on leaving") }
        }
    }

    // The visit's end and leaving

    private suspend fun endVisit() {
        synchronized(lock) {
            if (hasStopped || state.value.opening != SeenOpening.Settled) return
            seenRows.endVisit()
        }
        markSeenRowsAsRead()
        repass()
    }

    private suspend fun leave() {
        synchronized(lock) {
            hasStopped = true
            if (state.value.opening != SeenOpening.Settled) setOpening(SeenOpening.Abandoned)
        }
        markSeenRowsAsRead()
    }

    /**
     * Any way of leaving the chat: back, the arrow, a link to another room, a tab, signing out. The receipts go in the session's scope, and
     * the room, which waits for this controller's work from its start, is destroyed after them (W3 § 3.3).
     */
    fun stop() {
        if (!isTracking) return
        listeners.forEach { it.cancel() }
        intents.trySend(Intent.Leave)
        intents.close()
        // What still runs (the receipts of leaving, a lookup) finishes; nothing new starts
        scopeJob.complete()
    }
}

private fun TimelineItem.isMarker() = this is TimelineItem.Virtual && model == TimelineItemReadMarkerModel

/** The rows as "New" sees them, oldest first, and the way back to the timeline's items. */
private class SeenItems(
    val items: List<SeenRows.Item>,
    private val timelineItems: IdentityHashMap<SeenRows.Item, TimelineItem>,
    private val marker: TimelineItem?,
    private val source: List<TimelineItem>,
) {
    val rows: List<SeenRow> = items.flatMap { item ->
        when (item) {
            is SeenRows.Item.Event -> listOf(item.row)
            is SeenRows.Item.Fold -> item.rows
            SeenRows.Item.Marker, is SeenRows.Item.Virtual -> emptyList()
        }
    }

    /** The timeline's items in [placed]'s order, newest first; the same list when nothing moved. */
    fun placed(placed: List<SeenRows.Item>): List<TimelineItem> {
        if (placed.size == items.size && placed.indices.all { placed[it] === items[it] }) return source
        val markerItem = marker ?: TimelineItem.Virtual(SPIRAL_MARKER_ID, TimelineItemReadMarkerModel)
        return placed.asReversed().map { item -> if (item == SeenRows.Item.Marker) markerItem else timelineItems.getValue(item) }
    }

    companion object {
        private val SPIRAL_MARKER_ID = UniqueId("spiral_read_marker")

        fun of(rows: List<TimelineItem>, ownUserId: String): SeenItems {
            val map = IdentityHashMap<SeenRows.Item, TimelineItem>(rows.size)
            var marker: TimelineItem? = null
            val items = rows.asReversed().map { row ->
                val item = when (row) {
                    is TimelineItem.Event -> SeenRows.Item.Event(row.seenRow(ownUserId))
                    // A fold's events are oldest first already
                    is TimelineItem.GroupedEvents -> SeenRows.Item.Fold(row.events.map { it.seenRow(ownUserId) })
                    is TimelineItem.Virtual -> if (row.model == TimelineItemReadMarkerModel) {
                        marker = row
                        SeenRows.Item.Marker
                    } else {
                        SeenRows.Item.Virtual(row.id.value)
                    }
                }
                if (item != SeenRows.Item.Marker) map[item] = row
                item
            }
            return SeenItems(items, map, marker, rows)
        }

        private fun TimelineItem.Event.seenRow(ownUserId: String) = SeenRow(
            id = id.value,
            eventId = eventId?.value,
            senderId = senderId.value,
            timestamp = sentTimeMillis,
            isToolChangeByMe = senderId.value != ownUserId && (content as? SpiralToolRowContent)?.change?.isByYou == true,
        )
    }
}
