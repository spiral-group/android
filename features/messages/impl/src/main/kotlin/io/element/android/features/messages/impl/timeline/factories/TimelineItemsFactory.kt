/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.timeline.factories

import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.messages.impl.spiral.content.SpiralContentFactory
import io.element.android.features.messages.impl.spiral.rows.NotTranslatedFacts
import io.element.android.features.messages.impl.spiral.rows.RowsBuild
import io.element.android.features.messages.impl.spiral.rows.SpiralRows
import io.element.android.features.messages.impl.spiral.rows.TimelineRowsKind
import io.element.android.features.messages.impl.spiral.rows.TimelineRowsPass
import io.element.android.features.messages.impl.spiral.seen.TimelineSeenPass
import io.element.android.features.messages.impl.timeline.factories.event.TimelineItemEventFactory
import io.element.android.features.messages.impl.timeline.factories.virtual.TimelineItemVirtualFactory
import io.element.android.features.messages.impl.timeline.groups.TimelineItemGrouper
import io.element.android.features.messages.impl.timeline.model.ReadReceiptData
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemHiddenModel
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemReadMarkerModel
import io.element.android.libraries.androidutils.diff.DefaultDiffCacheInvalidator
import io.element.android.libraries.androidutils.diff.DiffCacheUpdater
import io.element.android.libraries.androidutils.diff.MutableListDiffCache
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.dateformatter.api.DateFormatter
import io.element.android.libraries.dateformatter.api.DateFormatterMode
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.api.timeline.item.event.MembershipChange
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.OtherMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.OtherState
import io.element.android.libraries.matrix.api.timeline.item.event.RedactedContent
import io.element.android.libraries.matrix.api.timeline.item.event.RoomMembershipContent
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.spiral.timeline.ProgressEvent
import io.element.android.libraries.spiral.timeline.ReadProgress
import io.element.android.libraries.spiral.timeline.ReadProgressState
import io.element.android.libraries.spiral.timeline.Reader
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map // AGENT-PLATFORM
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@AssistedInject
class TimelineItemsFactory(
    @Assisted private val config: TimelineItemsFactoryConfig, // AGENT-PLATFORM: its isDm seeds the rows pass
    eventItemFactoryCreator: TimelineItemEventFactory.Creator,
    private val dispatchers: CoroutineDispatchers,
    private val virtualItemFactory: TimelineItemVirtualFactory,
    private val timelineItemGrouper: TimelineItemGrouper,
    private val spiralRows: SpiralRows, // AGENT-PLATFORM
    private val sessionId: SessionId, // AGENT-PLATFORM
    private val dateFormatter: DateFormatter, // AGENT-PLATFORM: Seen by's times
) {
    @AssistedFactory
    interface Creator {
        fun create(config: TimelineItemsFactoryConfig): TimelineItemsFactory
    }

    private val eventItemFactory = eventItemFactoryCreator.create(config)

    // AGENT-PLATFORM: Spiral's pass over the built rows (W3 § 2.2), and what it was last given, so that it can run again alone
    private val rowsPass = TimelineRowsPass(config.rowsKind)
    private var rowsBuild = RowsBuild(isDm = config.isDm, hiddenInDm = emptySet())
    private var lastBuilt: List<TimelineItem>? = null

    // AGENT-PLATFORM: the live timeline's "New" (W3 § 3), set by the presenter that owns it, and whether the last items were the live ones
    var seenPass: TimelineSeenPass? = null
    private var isLiveBuild = true

    // AGENT-PLATFORM: the newest event of the items the last rows were built from, rows or not; it goes with them, never ahead
    private var lastLatestEventId: String? = null

    // AGENT-PLATFORM: who read how far, from every SDK event and never from the rows (W3 § 4)
    private val progress = ReadProgress(sessionId.value)
    val readProgress: StateFlow<ReadProgressState> = progress.state
    private var progressEvents = emptyList<ProgressEvent>()
    private var dmUserId: String? = null

    // AGENT-PLATFORM: the «Not translated» line, from every SDK event and never from the rows
    private val notTranslatedFacts = NotTranslatedFacts(sessionId)
    private var joinedMembers: Set<String>? = null
    private val mutableHasSkipMarkers = MutableStateFlow(false)
    private val _rows = MutableSharedFlow<BuiltRows>(replay = 1) // AGENT-PLATFORM: upstream's _timelineItems, with whose they are
    private val lock = Mutex()
    private val diffCache = MutableListDiffCache<TimelineItem>()
    private val diffCacheUpdater = DiffCacheUpdater<MatrixTimelineItem, TimelineItem>(
        diffCache = diffCache,
        detectMoves = false,
        // AGENT-PLATFORM: groups come from the rows pass over built rows, not from SDK neighbours, so a change rebuilds its own row only
        cacheInvalidator = DefaultDiffCacheInvalidator(),
        areItemsTheSame = { old, new ->
            when (old) {
                is MatrixTimelineItem.Event if new is MatrixTimelineItem.Event -> old.uniqueId == new.uniqueId
                is MatrixTimelineItem.Virtual if new is MatrixTimelineItem.Virtual -> old.uniqueId == new.uniqueId
                is MatrixTimelineItem.Event,
                is MatrixTimelineItem.Virtual,
                MatrixTimelineItem.Other,
                null -> false
            }
        },
        // AGENT-PLATFORM: a row is made again only for what it shows; with receipts not computed, it shows none (A15 § 10.2)
        areContentsTheSame = { old, new -> old == new || !config.computeReadReceipts && old.equalsButReceipts(new) },
    )

    // AGENT-PLATFORM
    val rows: Flow<BuiltRows> = _rows.distinctUntilChanged()
    val timelineItems: Flow<ImmutableList<TimelineItem>> = _rows.map { it.items }.distinctUntilChanged()

    /** AGENT-PLATFORM: rows and whether they are the live timeline's: a row's place in one timeline is another row's in the other. */
    data class BuiltRows(val items: ImmutableList<TimelineItem>, val isLive: Boolean)

    // AGENT-PLATFORM: whether the items are the live timeline's
    suspend fun replaceWith(timelineItems: List<MatrixTimelineItem>, isLive: Boolean = true) = withContext(dispatchers.computation) {
        lock.withLock {
            if (config.rowsKind == TimelineRowsKind.Messages) { // AGENT-PLATFORM
                progressEvents = timelineItems.progressEvents()
                progress.update(progressEvents, dmUserId)
                notTranslatedFacts.update(timelineItems)
                mutableHasSkipMarkers.value = notTranslatedFacts.hasMarkers
            }
            diffCacheUpdater.updateWith(timelineItems)
            // AGENT-PLATFORM
            rowsBuild = rowsBuild.copy(hiddenInDm = hiddenInDm(timelineItems), notTranslated = notTranslatedFacts.parents(joinedMembers), isLive = isLive)
            buildAndEmitTimelineItemStates(timelineItems, isLive) // AGENT-PLATFORM
            eventItemFactory.retainContents(timelineItems.mapNotNull { (it as? MatrixTimelineItem.Event)?.uniqueId }) // AGENT-PLATFORM
        }
    }

    /** AGENT-PLATFORM: the room became a DM or stopped being one: the same rows, passed again (A15 § 3.4). */
    suspend fun setIsDm(isDm: Boolean) = withContext(dispatchers.computation) {
        lock.withLock {
            if (rowsBuild.isDm == isDm) return@withLock
            rowsBuild = rowsBuild.copy(isDm = isDm)
            lastBuilt?.let { emitRows(it) }
        }
    }

    /** AGENT-PLATFORM: the DM's other person, whose receipt an agent's doesn't stand for (W3 § 4). */
    suspend fun setDmUserId(userId: String?) = withContext(dispatchers.computation) {
        lock.withLock {
            if (dmUserId == userId) return@withLock
            dmUserId = userId
            progress.update(progressEvents, userId)
        }
    }

    /** AGENT-PLATFORM: whether a «Not translated» marker is among the events, so the room's members are worth knowing. */
    val hasSkipMarkers: StateFlow<Boolean> = mutableHasSkipMarkers.asStateFlow()

    /** AGENT-PLATFORM: the room's joined members, whose agents' markers count; null while unknown (skipped-translation-marker.md § 5). */
    suspend fun setJoinedMembers(members: Set<String>?) = withContext(dispatchers.computation) {
        lock.withLock {
            if (joinedMembers == members) return@withLock
            joinedMembers = members
            val notTranslated = notTranslatedFacts.parents(members)
            if (notTranslated == rowsBuild.notTranslated) return@withLock
            rowsBuild = rowsBuild.copy(notTranslated = notTranslated)
            lastBuilt?.let { emitRows(it) }
        }
    }

    /** AGENT-PLATFORM: everyone who reached the event, whoever got furthest first, for Seen by (W3 § 4). */
    fun seenBy(eventId: EventId): ImmutableList<ReadReceiptData> = progress.state.value.readersOf(eventId.value)
        .map { ReadReceiptData(UserId(it.userId), dateFormatter.format(it.timestamp, mode = DateFormatterMode.TimeOrDate)) }
        .toImmutableList()

    /** AGENT-PLATFORM: the last rows through the passes again, for what changed beside them: "New" (A15 § 3.4). */
    suspend fun repass() = withContext(dispatchers.computation) {
        lock.withLock { lastBuilt?.let { emitRows(it) } }
    }

    /** AGENT-PLATFORM: the room's create event and my own joins, which a DM doesn't show (W3 § 2.1). */
    private fun hiddenInDm(timelineItems: List<MatrixTimelineItem>): Set<UniqueId> {
        var ids: MutableSet<UniqueId>? = null
        for (item in timelineItems) {
            val event = (item as? MatrixTimelineItem.Event)?.event ?: continue
            val content = event.content
            val isCreate = content is StateContent && content.content is OtherState.RoomCreate
            val isMyJoin = content is RoomMembershipContent && content.change == MembershipChange.JOINED && content.userId == sessionId
            val isHidden = isCreate || isMyJoin
            if (isHidden) (ids ?: HashSet<UniqueId>().also { ids = it }).add(item.uniqueId)
        }
        return ids ?: emptySet()
    }

    private suspend fun buildAndEmitTimelineItemStates(timelineItems: List<MatrixTimelineItem>, isLive: Boolean) { // AGENT-PLATFORM
        val newTimelineItemStates = ArrayList<TimelineItem>()
        for (index in diffCache.indices().reversed()) {
            val cacheItem = diffCache.get(index)
            if (cacheItem == null) {
                buildAndCacheItem(timelineItems, index)?.also { timelineItemState ->
                    newTimelineItemStates.add(timelineItemState)
                }
            } else if (!cacheItem.isHidden()) { // AGENT-PLATFORM
                newTimelineItemStates.add(cacheItem)
            }
        }
        lastBuilt = newTimelineItemStates // AGENT-PLATFORM
        lastLatestEventId = timelineItems.latestEventId() // AGENT-PLATFORM
        isLiveBuild = isLive // AGENT-PLATFORM: with the rows it describes, never ahead of them
        emitRows(newTimelineItemStates) // AGENT-PLATFORM
    }

    // AGENT-PLATFORM: upstream's grouper and read marker rule between Spiral's two steps
    private suspend fun emitRows(built: List<TimelineItem>) {
        val result = timelineItemGrouper.group(rowsPass.visible(built, rowsBuild))
            .withoutReadMarkerAtTheBottom()
            .let { rows -> rowsPass.process(rows) { seenPass?.process(it, isLiveBuild, lastLatestEventId) ?: it } }
            .toImmutableList()
        _rows.emit(BuiltRows(items = result, isLive = isLiveBuild)) // AGENT-PLATFORM
    }

    /**
     * The read marker separates the events which have been read from the unread ones. When all the events after it
     * are filtered out, the marker becomes the last item of the timeline and draws the "new messages" line at the
     * very bottom of the screen, with nothing left to separate, so it is not rendered.
     *
     * Items are ordered from the most recent one (index 0, at the bottom of the screen) to the oldest one, and the
     * marker is kept when it is the only item, so that the timeline is not empty.
     */
    private fun List<TimelineItem>.withoutReadMarkerAtTheBottom(): List<TimelineItem> {
        val bottomItem = firstOrNull()
        val isReadMarker = (bottomItem as? TimelineItem.Virtual)?.model is TimelineItemReadMarkerModel
        return if (isReadMarker && size > 1) {
            drop(1)
        } else {
            this
        }
    }

    private suspend fun buildAndCacheItem(
        timelineItems: List<MatrixTimelineItem>,
        index: Int,
    ): TimelineItem? {
        val timelineItem =
            when (val currentTimelineItem = timelineItems[index]) {
                is MatrixTimelineItem.Event -> {
                    val spiral = spiralRows.classify(currentTimelineItem.event) // AGENT-PLATFORM: its JSON read once
                    // AGENT-PLATFORM: a «Not translated» marker redacted in place is no «Message deleted» row (marker contract 5b)
                    val isRemovedMarker = currentTimelineItem.event.content is RedactedContent && notTranslatedFacts.isKnownMarker(currentTimelineItem.uniqueId)
                    if (
                        currentTimelineItem.event.isKeyVerificationRequest() ||
                        spiral == SpiralContentFactory.Result.Hidden || // AGENT-PLATFORM
                        isRemovedMarker // AGENT-PLATFORM
                    ) {
                        TimelineItem.Virtual(currentTimelineItem.uniqueId, TimelineItemHiddenModel) // AGENT-PLATFORM: cached, never built again
                    } else {
                        // AGENT-PLATFORM: groups are the rows pass's, over built rows (W3 § 5); a tools row as classified
                        eventItemFactory.create(
                            currentTimelineItem,
                            rowsPass.lastPosition(currentTimelineItem.uniqueId),
                            (spiral as? SpiralContentFactory.Result.Row)?.content,
                        )
                    }
                }
                is MatrixTimelineItem.Virtual -> virtualItemFactory.create(currentTimelineItem)
                MatrixTimelineItem.Other -> null
            }
        diffCache[index] = timelineItem
        return timelineItem?.takeUnless { it.isHidden() } // AGENT-PLATFORM
    }
}

private fun TimelineItem.isHidden() = this is TimelineItem.Virtual && model == TimelineItemHiddenModel // AGENT-PLATFORM

/** AGENT-PLATFORM: the same event, but for who read it: a copy is made only for events that differ, which a receipt's move is. */
private fun MatrixTimelineItem?.equalsButReceipts(other: MatrixTimelineItem?): Boolean =
    this is MatrixTimelineItem.Event && other is MatrixTimelineItem.Event && uniqueId == other.uniqueId &&
        event.receipts != other.event.receipts && event.copy(receipts = other.event.receipts) == other.event

private fun EventTimelineItem.isKeyVerificationRequest(): Boolean {
    val messageType = (content as? MessageContent)?.type
    return messageType is OtherMessageType && messageType.isKeyVerificationRequest
}

/** AGENT-PLATFORM: every SDK event as the read progress sees it; an edit or a removal in flight is not on the server (W3 § 4). */
private fun List<MatrixTimelineItem>.progressEvents(): List<ProgressEvent> = mapNotNull { item ->
    val event = (item as? MatrixTimelineItem.Event)?.event ?: return@mapNotNull null
    val pending = listOf(event.localSendState, event.editSendState, event.redactionSendState)
    ProgressEvent(
        id = event.eventId?.value ?: item.uniqueId.value,
        isOwnMessage = event.isOwn,
        isOnServer = event.eventId != null && pending.all { it == null || it is LocalEventSendState.Sent },
        receipts = event.receipts.sortedByDescending { it.timestamp }.map { Reader(it.userId.value, it.timestamp) },
    )
}

/** AGENT-PLATFORM: the newest event the server has among the timeline's items, rows or not. */
internal fun List<MatrixTimelineItem>.latestEventId(): String? =
    asReversed().firstNotNullOfOrNull { (it as? MatrixTimelineItem.Event)?.event?.eventId?.value }
