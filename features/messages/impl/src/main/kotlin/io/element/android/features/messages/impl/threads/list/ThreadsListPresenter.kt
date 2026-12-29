/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.threads.list

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.features.messages.impl.timeline.factories.event.TimelineItemContentFactory
import io.element.android.features.messages.impl.utils.messagesummary.MessageSummaryFormatter
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.dateformatter.api.DateFormatter
import io.element.android.libraries.dateformatter.api.DateFormatterMode
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.threads.ThreadListPaginationStatus
import io.element.android.libraries.matrix.ui.model.getAvatarData
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

@Inject
class ThreadsListPresenter(
    private val room: JoinedRoom,
    private val timelineItemContentFactory: TimelineItemContentFactory,
    private val messageSummaryFormatter: MessageSummaryFormatter,
    private val dateFormatter: DateFormatter,
) : Presenter<ThreadsListState> {
    @Composable
    override fun present(): ThreadsListState {
        val coroutineScope = rememberCoroutineScope()
        val threadsListService = room.threadsListService

        val threads by produceState(initialValue = persistentListOf(), key1 = threadsListService) {
            // AGENT-PLATFORM: the first page is read below, where a failure is kept (decision 357)
            threadsListService.subscribeToItemUpdates()
                .collect { items ->
                    Timber.d("Received thread list update with ${items.size} items")
                    value = items.map { item ->
                        val rootTimelineEvent = item.rootEvent.content?.let {
                            timelineItemContentFactory.create(
                                itemContent = it,
                                eventId = item.rootEvent.eventId,
                                isEditable = false,
                                sender = item.rootEvent.senderId,
                                senderProfile = item.rootEvent.senderProfile,
                            )
                        }
                        val rootEventText = rootTimelineEvent?.let { messageSummaryFormatter.format(it) }

                        val latestTimelineEvent = item.latestEvent?.let { latestEvent ->
                            latestEvent.content?.let {
                                timelineItemContentFactory.create(
                                    itemContent = it,
                                    eventId = latestEvent.eventId,
                                    isEditable = false,
                                    sender = latestEvent.senderId,
                                    senderProfile = latestEvent.senderProfile,
                                )
                            }
                        }
                        val latestEventText = latestTimelineEvent?.let { messageSummaryFormatter.format(it) }

                        val formattedTimestamp = dateFormatter.format(
                            timestamp = item.latestEvent?.timestamp ?: item.rootEvent.timestamp,
                            mode = DateFormatterMode.TimeOrDate,
                            useRelative = true,
                        )

                        ThreadListRowItem(
                            item = item,
                            rootEventText = rootEventText,
                            latestEventText = latestEventText,
                            formattedTimestamp = formattedTimestamp,
                        )
                    }.toImmutableList()
                }
        }

        val paginationStatus by produceState<ThreadListPaginationStatus>(
            initialValue = ThreadListPaginationStatus.Idle(hasMoreToLoad = true),
            key1 = threadsListService
        ) {
            threadsListService
                .subscribeToPaginationUpdates()
                .collect { value = it }
        }

        val roomInfo by room.roomInfoFlow.collectAsState()

        val heroes by remember {
            derivedStateOf { roomInfo.heroes.map { it.getAvatarData(AvatarSize.CurrentUserTopBar) }.toImmutableList() }
        }

        // AGENT-PLATFORM (decision 357): a failed read waits for Retry, and an empty page reads its first pages itself
        var hasFailedToLoad by remember { mutableStateOf(false) }
        var isReading by remember { mutableStateOf(false) }

        fun readNextPage() {
            val canRead = !hasFailedToLoad && !isReading && (paginationStatus as? ThreadListPaginationStatus.Idle)?.hasMoreToLoad == true
            if (!canRead) {
                Timber.d("Not paginating, current status: $paginationStatus, failed: $hasFailedToLoad")
                return
            }
            isReading = true
            coroutineScope.launch {
                threadsListService.paginate()
                    .onFailure {
                        Timber.w(it, "Failed to paginate thread list")
                        hasFailedToLoad = true
                    }
                isReading = false
            }
        }

        // Read again when a read ends or the state moves, while the page has no row: the state may have come during the read
        LaunchedEffect(threads.isEmpty(), paginationStatus, hasFailedToLoad, isReading) {
            if (threads.isEmpty()) readNextPage()
        }

        // The state reaches here before the rows, which take two hops: an end without a row is «no threads» only once it has held
        // as long as the placeholders wait, so that a room's rows never follow a flash of the empty page
        val read = threadsListContent(threads.isNotEmpty(), hasFailedToLoad, paginationStatus)
        var hasEmptyHeld by remember { mutableStateOf(false) }
        LaunchedEffect(read == ThreadsListContent.Empty) {
            hasEmptyHeld = false
            if (read == ThreadsListContent.Empty) {
                delay(PLACEHOLDER_DELAY)
                hasEmptyHeld = true
            }
        }

        fun handleEvent(event: ThreadsListEvent) {
            when (event) {
                ThreadsListEvent.Paginate -> readNextPage() // AGENT-PLATFORM
                ThreadsListEvent.Retry -> {
                    hasFailedToLoad = false
                    readNextPage()
                }
            }
        }

        return ThreadsListState(
            threads = threads,
            roomId = room.roomId,
            roomName = roomInfo.name ?: room.roomId.value,
            roomAvatarUrl = roomInfo.avatarUrl,
            isRoomTombstoned = roomInfo.successorRoom != null,
            heroes = heroes,
            isDm = roomInfo.isDm, // AGENT-PLATFORM
            content = if (read == ThreadsListContent.Empty && !hasEmptyHeld) ThreadsListContent.Loading else read, // AGENT-PLATFORM
            hasFailedToLoad = hasFailedToLoad, // AGENT-PLATFORM
            isPaginating = paginationStatus == ThreadListPaginationStatus.Loading, // AGENT-PLATFORM
            eventSink = ::handleEvent,
        )
    }
}
