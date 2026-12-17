/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.share.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.share.api.OnSharedData
import io.element.android.features.share.api.ShareIntentData
import io.element.android.libraries.core.bool.orFalse
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomLeaveWork
import io.element.android.libraries.mediaupload.api.MediaOptimizationConfigProviderFactory
import io.element.android.libraries.mediaupload.api.MediaSenderRoomFactory
import io.element.android.services.appnavstate.api.ActiveRoomsHolder
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.hours

@ContributesBinding(AppScope::class)
class DefaultShareDataSender(
    private val mediaSenderRoomFactory: MediaSenderRoomFactory,
    private val mediaOptimizationConfigProviderFactory: MediaOptimizationConfigProviderFactory,
    private val activeRoomsHolder: ActiveRoomsHolder,
    private val onSharedData: OnSharedData,
    private val roomLeaveWork: RoomLeaveWork, // AGENT-PLATFORM: a borrowed room outlives the chat's Back until the share is sent
    private val sharedFileGuard: SpiralSharedFileGuard, // AGENT-PLATFORM: no file of our private storage is sent (security baseline F4)
) : ShareDataSender {
    override suspend fun send(
        client: MatrixClient,
        shareIntentData: ShareIntentData,
        roomIds: List<RoomId>,
    ): Result<Unit> = runCatchingExceptions {
        val result = when (shareIntentData) {
            is ShareIntentData.PlainText -> {
                roomIds
                    .map { roomId ->
                        // AGENT-PLATFORM: a held room is borrowed, a loaded one destroyed (see withJoinedRoom)
                        client.withJoinedRoom(roomId) { room ->
                            room.liveTimeline.sendMessage(
                                body = shareIntentData.content,
                                htmlBody = null,
                                intentionalMentions = emptyList(),
                            ).isSuccess
                        }.orFalse()
                    }
                    .all { it }
            }
            is ShareIntentData.Uris -> {
                val checked = sharedFileGuard.check(shareIntentData.uris) // AGENT-PLATFORM: none of our private files (F4)
                val filesToShare = checked.sendable // AGENT-PLATFORM: see above
                if (filesToShare.isEmpty()) {
                    false
                } else {
                    // The media optimization config is the same for all the files and all the rooms
                    val mediaOptimizationConfig = mediaOptimizationConfigProviderFactory.create(client).get()
                    roomIds
                        .map { roomId ->
                            // AGENT-PLATFORM: a held room is borrowed, a loaded one destroyed on every path (see withJoinedRoom)
                            client.withJoinedRoom(roomId) { room ->
                                val mediaSender = mediaSenderRoomFactory.create(client = client, room = room)
                                filesToShare
                                    .map { fileToShare ->
                                        val result = mediaSender.sendMedia(
                                            caption = shareIntentData.text,
                                            uri = fileToShare.uri,
                                            mimeType = fileToShare.mimeType,
                                            mediaOptimizationConfig = mediaOptimizationConfig,
                                        )
                                        // If the coroutine was cancelled, rethrow the exception (AGENT-PLATFORM: the room is destroyed by withJoinedRoom)
                                        val cancellationException = result.exceptionOrNull() as? CancellationException
                                        if (cancellationException != null) {
                                            throw cancellationException
                                        }
                                        result.isSuccess
                                    }
                                    .all { isSuccess -> isSuccess }
                            }.orFalse()
                        }
                        .all { it } && !checked.withheld // AGENT-PLATFORM: a file kept back fails the share (F4)
                }
            }
        }

        // Handle post-processing of shared data
        onSharedData(shareIntentData)

        if (!result) {
            error("Failed to handle incoming share intent")
        }
    }

    /**
     * AGENT-PLATFORM: runs [block] on the room [roomId], or returns null when it isn't a joined room.
     * An open chat's room is borrowed by its id and never destroyed: upstream only looked at the last opened chat, so a share into a
     * chat under another one loaded a new instance that nobody destroyed, its timeline left live. A room loaded here is destroyed on
     * every path, failure and cancellation included. A borrowed room's send is work on it ([RoomLeaveWork]): leaving the chat while a large
     * video uploads destroyed the room under the upload, which then never arrived and said nothing.
     *
     * The chat may be left between finding its room and registering the send (its `onDestroy` takes the room out of the holder, then
     * destroys it after the work registered so far, here none). So the room is borrowed only if the chat still holds it once the send is
     * registered: a chat left later waits for the send. One left meanwhile lets the work go at once, and the share loads a room of its own.
     */
    private suspend fun <T> MatrixClient.withJoinedRoom(roomId: RoomId, block: suspend (JoinedRoom) -> T): T? {
        borrowHeldRoom(roomId)?.let { (held, work) ->
            try {
                return block(held)
            } finally {
                work.complete()
            }
        }
        val loaded = getJoinedRoom(roomId) ?: return null
        try {
            return block(loaded)
        } finally {
            loaded.destroy()
        }
    }

    /** AGENT-PLATFORM: the chat's held room [roomId] with the send registered as work on it, or null when no chat holds it once registered. */
    private suspend fun MatrixClient.borrowHeldRoom(roomId: RoomId): Pair<JoinedRoom, CompletableJob>? {
        while (true) {
            val held = activeRoomsHolder.getActiveRoomMatching(sessionId, roomId) ?: return null
            val work = Job(currentCoroutineContext().job)
            roomLeaveWork.register(held, work, SHARE_TIME_LIMIT)
            if (activeRoomsHolder.getActiveRoomMatching(sessionId, roomId) === held) return held to work
            // Left meanwhile, and maybe destroyed already: nothing is to wait for this work. Another flow may hold the room still
            work.complete()
        }
    }

    private companion object {
        /**
         * How long a chat left during a share keeps its room for the share. The share's work ends once the SDK's send queue has the media
         * (`send_attachment` with the send queue): the upload is the queue's from then on, its local echo in the room's timeline, and needs
         * no room of ours. So this bounds the media's preparation only, which for a long video on a slow phone can outlast ten minutes; one
         * that hangs keeps the left chat's room an hour, not for ever.
         */
        val SHARE_TIME_LIMIT = 1.hours
    }
}
