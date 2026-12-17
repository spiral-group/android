/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.yours

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.threads.ThreadListItem
import io.element.android.libraries.matrix.api.room.threads.ThreadListPaginationStatus
import io.element.android.libraries.matrix.api.room.threads.ThreadsListService
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.matrix.api.timeline.item.event.InteractiveDraftMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.jvm.optionals.getOrNull
import kotlin.time.Duration.Companion.milliseconds

/**
 * «Yours» for the catalogue opened over [publishRoomId] (I7 § 1.5, iOS `InteractivePostCatalogScreenViewModel` `load`/`rebuild`): the
 * threads of each DM [dms] names, read through its room's thread list (two pages, as iOS), the ones whose root P-7 reads as a request
 * ([SpiralPostArtifacts.requestRoomName] over [formats]), newest activity first. The lists stay open while «Yours» shows, so a thread
 * that moves takes its new place. Nothing read is Empty; a read that failed and left nothing is Failed, never Empty.
 */
class SpiralYoursPresenter(
    private val publishRoomId: RoomId,
    private val dms: SpiralYoursDms,
    private val client: MatrixClient,
    private val artifacts: SpiralPostArtifacts,
    private val formats: SpiralRequestBodyFormats,
    private val navigator: SpiralYoursNavigator,
    private val starting: StateFlow<Boolean>,
    private val snackbarDispatcher: SnackbarDispatcher,
) : Presenter<SpiralYoursState> {
    @Composable
    override fun present(): SpiralYoursState {
        var attempt by remember { mutableIntStateOf(0) }
        // An agent's DM still an invite has no threads to read: once the person accepts it, read again, the list kept meanwhile
        var unjoined by remember { mutableStateOf(emptyList<RoomId>()) }
        var joins by remember { mutableIntStateOf(0) }
        var content by remember { mutableStateOf<YoursContent>(YoursContent.Loading) }

        LaunchedEffect(unjoined) {
            if (unjoined.isEmpty()) return@LaunchedEffect
            unjoined.map { id -> client.getRoomInfoFlow(id) }.merge()
                .first { it.getOrNull()?.currentUserMembership == CurrentUserMembership.JOINED }
            joins++
        }

        LaunchedEffect(attempt, joins) {
            val isQuiet = content is YoursContent.Threads || content is YoursContent.Empty
            if (!isQuiet) content = YoursContent.Loading
            val dmIds = dms.read().getOrElse {
                Timber.w(it, "The agents' DMs couldn't be read for «Yours»")
                // Read again once an agent DM is joined: what was shown stays
                if (!isQuiet) content = YoursContent.Failed
                return@LaunchedEffect
            }
            // Only the joined ones have threads to read, as iOS
            val rooms = dmIds.mapNotNull { client.getJoinedRoom(it) }
            unjoined = dmIds.filter { id -> rooms.none { it.roomId == id } }
            try {
                show(rooms) { if (!isQuiet || it != YoursContent.Loading) content = it }
            } finally {
                rooms.forEach(JoinedRoom::destroy)
            }
        }

        fun handleEvent(event: SpiralYoursEvent) {
            when (event) {
                SpiralYoursEvent.Retry -> attempt++
                is SpiralYoursEvent.Open -> navigator.openThread(event.thread.dmRoomId, event.thread.threadId, publishRoomId)
                SpiralYoursEvent.DescribeNew -> navigator.describeNew()
            }
        }

        // The room's «Starting chat…» and its snackbar sit under the catalogue: a start asked here shows here
        val isStarting by starting.collectAsState()
        val snackbarMessage by snackbarDispatcher.collectSnackbarMessageAsState()
        return SpiralYoursState(content = content, isStarting = isStarting, snackbarMessage = snackbarMessage, eventSink = ::handleEvent)
    }

    /**
     * Reads [rooms]' first pages, and shows their request threads from then on, as long as the caller runs. A read's end is not the list's
     * answer: its rows reach the list on another dispatcher than the read's, so nothing found (Empty, Failed) shows only once the lists have
     * held nothing as long as the threads list waits before its own «no threads» (decision 357), and a row that comes takes its place.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun show(rooms: List<JoinedRoom>, onContent: (YoursContent) -> Unit) {
        if (rooms.isEmpty()) return onContent(YoursContent.Empty)
        val given = formats.all()
        // null while the pages are read, then whether a read failed
        val hasFailed = MutableStateFlow<Boolean?>(null)
        val threads = combine(rooms.map { room -> room.threadsListService.subscribeToItemUpdates().map { items -> items.requests(room.roomId, given) } }) {
            it.toList().flatten().sortedByDescending(SpiralYoursThread::lastActivity)
        }
        coroutineScope {
            launch { hasFailed.value = rooms.map { it.threadsListService.readPages() }.any { !it } }
            combine(threads, hasFailed) { found, failed ->
                when {
                    failed == null -> YoursContent.Loading
                    found.isNotEmpty() -> YoursContent.Threads(found.toImmutableList())
                    failed -> YoursContent.Failed
                    else -> YoursContent.Empty
                }
            }.transformLatest { content ->
                if (content == YoursContent.Empty || content == YoursContent.Failed) delay(NOTHING_FOUND_HOLD)
                emit(content)
            }.collect(onContent)
        }
    }

    /** Two pages, fewer when the list ends first, then the list's own word that it is idle; false when a page failed. */
    private suspend fun ThreadsListService.readPages(): Boolean {
        repeat(PAGES) {
            if (!idle().hasMoreToLoad) return true
            paginate().onFailure {
                Timber.w(it, "A DM's threads couldn't be read for «Yours»")
                return false
            }
        }
        idle()
        return true
    }

    private suspend fun ThreadsListService.idle() =
        subscribeToPaginationUpdates().first { it is ThreadListPaginationStatus.Idle } as ThreadListPaginationStatus.Idle

    /** The threads whose root Rust reads as a request, each for the room it names. */
    private fun List<ThreadListItem>.requests(dmRoomId: RoomId, given: List<String>): List<SpiralYoursThread> = mapNotNull { thread ->
        val root = (thread.rootEvent.content as? MessageContent)?.body ?: return@mapNotNull null
        val room = artifacts.requestRoomName(root, given) ?: return@mapNotNull null
        val latest = thread.latestEvent
        val latestMessage = latest?.content as? MessageContent
        SpiralYoursThread(
            dmRoomId = dmRoomId,
            threadId = thread.threadId,
            madeForRoom = room,
            lastActivity = latest?.timestamp ?: thread.rootEvent.timestamp,
            title = (latestMessage?.type as? InteractiveDraftMessageType)?.title,
            lastMessage = latestMessage?.body,
        )
    }
}

/** Two pages: a thread list page is a few dozen threads, and the catalogue is for the recent ones (iOS). */
private const val PAGES = 2

/** As long as the threads list holds its «no threads» back (`PLACEHOLDER_DELAY`), for the rows' hop to the list. */
private val NOTHING_FOUND_HOLD = 250.milliseconds
