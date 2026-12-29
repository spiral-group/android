/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaviewer.impl.datasource

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.TimelineException // AGENT-PLATFORM
import io.element.android.libraries.matrix.api.timeline.item.event.toEventOrTransactionId
import io.element.android.libraries.mediaviewer.impl.model.GroupedMediaItems
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job // AGENT-PLATFORM
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow // AGENT-PLATFORM
import kotlinx.coroutines.flow.StateFlow // AGENT-PLATFORM
import kotlinx.coroutines.flow.asStateFlow // AGENT-PLATFORM
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

interface MediaGalleryDataSource {
    val isReady: Boolean
    fun start(coroutineScope: CoroutineScope)
    fun groupedMediaItemsFlow(): Flow<AsyncData<GroupedMediaItems>>
    fun getLastData(): AsyncData<GroupedMediaItems>

    // AGENT-PLATFORM: says whether the page came, so Media and files can offer Retry (W10 § 6.3)
    suspend fun loadMore(direction: Timeline.PaginationDirection): Result<Unit>

    // AGENT-PLATFORM: starts again after a first load that failed (W10 § 6.3)
    fun restart(coroutineScope: CoroutineScope) = start(coroutineScope)

    /**
     * AGENT-PLATFORM: why the timeline couldn't be read while what was already known stays shown (a focused viewer keeps the
     * item it was opened on), so that the ends say so with Retry instead of loading for ever; null otherwise.
     */
    val readFailure: StateFlow<Throwable?> get() = NO_READ_FAILURE
    suspend fun deleteItem(eventId: EventId)
}

@SingleIn(RoomScope::class)
@ContributesBinding(RoomScope::class)
class TimelineMediaGalleryDataSource(
    private val room: BaseRoom,
    private val mediaTimeline: MediaTimeline,
    private val timelineMediaItemsFactory: TimelineMediaItemsFactory,
    private val mediaItemsPostProcessor: MediaItemsPostProcessor,
) : MediaGalleryDataSource {
    private var timeline: Timeline? = null

    private val groupedMediaItemsFlow = MutableSharedFlow<AsyncData<GroupedMediaItems>>(replay = 1, extraBufferCapacity = 10)

    override fun groupedMediaItemsFlow(): Flow<AsyncData<GroupedMediaItems>> = groupedMediaItemsFlow

    override fun getLastData(): AsyncData<GroupedMediaItems> = groupedMediaItemsFlow.replayCache.firstOrNull()
        ?: mediaTimeline.cache?.let { AsyncData.Success(it) }
        ?: AsyncData.Uninitialized

    private val isStarted = AtomicBoolean(false)

    // AGENT-PLATFORM: the running read of the timeline, so that a Retry starts no second one beside it
    private var running: Job? = null

    // AGENT-PLATFORM: the first read failed, and one Retry may start another
    private val firstReadFailed = AtomicBoolean(false)

    // AGENT-PLATFORM
    private val readFailureFlow = MutableStateFlow<Throwable?>(null)
    override val readFailure: StateFlow<Throwable?> = readFailureFlow.asStateFlow()

    override val isReady: Boolean get() = isStarted.get() && timeline != null

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun start(coroutineScope: CoroutineScope) {
        if (!isStarted.compareAndSet(false, true)) {
            Timber.w("MediaGalleryDataSource for room ${room.roomId} is already started, ignoring subsequent start call")
            return
        }
        flow {
            val cache = mediaTimeline.cache
            if (cache != null) {
                groupedMediaItemsFlow.emit(AsyncData.Success(cache))
            } else {
                groupedMediaItemsFlow.emit(AsyncData.Loading())
            }
            mediaTimeline.getTimeline().fold(
                {
                    Timber.d("Timeline media data source flow started for room ${room.roomId}")
                    timeline = it
                    emit(it)
                },
                {
                    Timber.e(it, "Failed to get media timeline for room ${room.roomId}")
                    firstReadFailed.set(true) // AGENT-PLATFORM
                    if (cache == null) {
                        groupedMediaItemsFlow.emit(AsyncData.Failure(it))
                    } else {
                        readFailureFlow.value = it // AGENT-PLATFORM: the known items stay, their ends offer Retry
                    }
                },
            )
        }.flatMapLatest { timeline ->
            timeline.timelineItems.onEach {
                timelineMediaItemsFactory.replaceWith(
                    timelineItems = it,
                )
            }
        }.flatMapLatest {
            timelineMediaItemsFactory.timelineItems
        }
        .distinctUntilChanged()
        .map { timelineItems ->
            val groupedItems = mediaItemsPostProcessor.process(mediaItems = timelineItems)
            mediaTimeline.orCache(groupedItems)
        }
        .onEach { groupedMediaItems ->
            groupedMediaItemsFlow.emit(AsyncData.Success(groupedMediaItems))
        }
            .onCompletion {
                timeline?.let { currentTimeline ->
                    Timber.d("Timeline media gallery data source flow completed for room ${room.roomId}, closing timeline")
                    currentTimeline.close()
                }
            }
            // AGENT-PLATFORM: closed by the first screen that left, the shared timeline was dead for every next one in the same visit
            .launchIn(if (mediaTimeline.isReadWithTheRoom) room.roomCoroutineScope else coroutineScope)
            .also { running = it } // AGENT-PLATFORM
    }

    override suspend fun loadMore(direction: Timeline.PaginationDirection): Result<Unit> { // AGENT-PLATFORM: with its result
        val timeline = timeline ?: return Result.success(Unit).also {
            Timber.w("Timeline is not ready yet, cannot load more media items for room ${room.roomId}")
        }
        // AGENT-PLATFORM: a page already on its way is no failure to say with Retry: its end asks for the next one by itself
        val page = timeline.paginate(direction)
        return if (page.exceptionOrNull() is TimelineException.CannotPaginate) Result.success(Unit) else page.map { }
    }

    // AGENT-PLATFORM: a first load that failed completed the flow; the next start may run (W10 § 6.3)
    override fun restart(coroutineScope: CoroutineScope) {
        // Once per failure, or when nothing is reading any more: a second Retry tap starts no second read beside the first
        val mayRestart = firstReadFailed.compareAndSet(true, false) || running?.isActive != true
        if (!mayRestart) {
            Timber.w("The media timeline of room ${room.roomId} is still being read, ignoring the restart")
            return
        }
        running?.cancel()
        readFailureFlow.value = null
        isStarted.set(false)
        start(coroutineScope)
    }

    override suspend fun deleteItem(eventId: EventId) {
        timeline?.redactEvent(
            eventOrTransactionId = eventId.toEventOrTransactionId(),
            reason = null,
        ) ?: Timber.w("Timeline is not ready yet, cannot delete media item with eventId $eventId for room ${room.roomId}")
    }
}

// AGENT-PLATFORM: the read failure of a data source that never fails while showing known items
private val NO_READ_FAILURE: StateFlow<Throwable?> = MutableStateFlow(null)
