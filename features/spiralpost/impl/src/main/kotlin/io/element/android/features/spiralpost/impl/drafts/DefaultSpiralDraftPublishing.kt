/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.drafts

import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralpost.api.SpiralAppPublishException
import io.element.android.features.spiralpost.api.SpiralAppPublisher
import io.element.android.features.spiralpost.api.SpiralDraft
import io.element.android.features.spiralpost.api.SpiralDraftOutcome
import io.element.android.features.spiralpost.api.SpiralDraftPublishing
import io.element.android.features.spiralpost.api.SpiralDraftVerdict
import io.element.android.features.spiralpost.api.SpiralSendNotNowException
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.features.spiralpost.api.SpiralUpdateRefusal
import io.element.android.libraries.core.extensions.mapCatchingExceptions
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.events.sendLogDescription
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostEditRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPublishDestination
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.services.toolbox.api.strings.StringProvider
import kotlinx.coroutines.CancellationException
import timber.log.Timber

/**
 * [SpiralDraftPublishing] (I6 § 2.6, § 2.7, iOS `TimelineViewModel+InteractiveDraft`). Where a draft goes is the posts crate's answer
 * (`spiral_post_publish_destination`) over the thread's newest marker, which the SDK reads from the server and orders
 * (`Room.spiral_post_live_post`); the app orders nothing and checks only that the person is in that room. Packing, the post's content,
 * the edit's content and the marker's content are the crate's and the SDK's; the words are the app's.
 */
@ContributesBinding(SessionScope::class)
class DefaultSpiralDraftPublishing(
    private val client: MatrixClient,
    private val artifacts: SpiralPostArtifacts,
    private val publisher: SpiralAppPublisher,
    private val stringProvider: StringProvider,
) : SpiralDraftPublishing {
    override suspend fun livePost(draft: SpiralDraft, thread: BaseRoom): Result<SpiralLivePostMarker?> =
        thread.spiral.events.livePost(draft.threadRoot, draft.eventId).onFailure {
            if (it is CancellationException) throw it
            Timber.w("A generation thread's live post couldn't be read: ${it.javaClass.simpleName}")
        }

    override fun destination(
        draft: SpiralDraft,
        thread: BaseRoom,
        livePost: SpiralLivePostMarker?,
        publishRoomId: String?,
    ): Result<SpiralPublishDestination> = runCatchingExceptions {
        artifacts.publishDestination(
            hereRoomId = thread.roomId.value,
            livePost = livePost,
            publishRoomId = publishRoomId,
            draftTargetRoomId = draft.targetRoomId,
            draftSender = draft.sender.value,
            ownUserId = client.sessionId.value,
        )
    }

    override suspend fun publish(
        draft: SpiralDraft,
        sendable: SpiralDraftVerdict.Sendable,
        thread: BaseRoom,
        destination: SpiralPublishDestination,
        asNew: Boolean,
        sheet: SpiralSendRefusalSheet?,
    ): SpiralDraftOutcome {
        val update = destination.update?.takeUnless { asNew }
        val roomId = runCatchingExceptions { RoomId(update?.roomId ?: destination.publishRoomId) }.getOrElse {
            Timber.w("A draft's destination isn't a room id")
            return SpiralDraftOutcome.Failed
        }
        // A room the person isn't in is a failure, never here (I6 § 2.6 step 3)
        val room = client.getJoinedRoom(roomId) ?: run {
            Timber.w("A draft's destination is a room the person isn't in")
            return SpiralDraftOutcome.Failed
        }
        return room.use {
            val roomName = room.info().name ?: update?.roomName?.takeIf { name -> name.isNotEmpty() } ?: roomId.value
            if (update != null) {
                update(draft, sendable, thread, room, update.copy(roomName = roomName), sheet)
            } else {
                publishNew(draft, sendable, thread, room, roomName, sheet)
            }
        }
    }

    private suspend fun update(
        draft: SpiralDraft,
        sendable: SpiralDraftVerdict.Sendable,
        thread: BaseRoom,
        room: BaseRoom,
        live: SpiralLivePostMarker,
        sheet: SpiralSendRefusalSheet?,
    ): SpiralDraftOutcome {
        val eventId = runCatchingExceptions { EventId(live.eventId) }
            .getOrElse { return SpiralDraftOutcome.NotUpdated(SpiralUpdateRefusal.NotUpdatable) }
        // The edit goes through the same refusal path as a new post: «Updated» is said only once the server has it
        publisher.update(sendable.packed.packed, sendable.packed.post, room, eventId, rawSend(room, sheet)).onFailure { return it.outcome() }
        val body = stringProvider.getString(SpiralStrings.screen_room_interactive_post_marker_updated, sendable.packed.post.title, live.roomName)
        writeMarker(thread, draft, live, SpiralLivePostAction.Updated, body)
        return SpiralDraftOutcome.Updated(room.roomId, live.roomName, live)
    }

    private suspend fun publishNew(
        draft: SpiralDraft,
        sendable: SpiralDraftVerdict.Sendable,
        thread: BaseRoom,
        room: BaseRoom,
        roomName: String,
        sheet: SpiralSendRefusalSheet?,
    ): SpiralDraftOutcome {
        val eventId = publisher.publish(sendable.packed.packed, sendable.packed.post, room, rawSend(room, sheet)).getOrElse { return it.outcome() }
        val marker = SpiralLivePostMarker(roomId = room.roomId.value, eventId = eventId.value, roomName = roomName)
        val body = stringProvider.getString(SpiralStrings.screen_room_interactive_post_marker_published, roomName)
        writeMarker(thread, draft, marker, SpiralLivePostAction.Published, body)
        return SpiralDraftOutcome.Published(room.roomId, roomName, eventId, marker)
    }

    /** A post's or an edit's content, sent raw into [room]: a refusal for devices or an identity goes to [sheet] (the resolve sheet). */
    private fun rawSend(room: BaseRoom, sheet: SpiralSendRefusalSheet?) = refusalRawSend(room, sheet)

    /**
     * The thread's marker, so a later draft updates this post: its send returns once the server has it, so the thread's next read holds it
     * (read-after-write, DEBT). A failed marker is logged only (iOS the same).
     */
    private suspend fun writeMarker(thread: BaseRoom, draft: SpiralDraft, marker: SpiralLivePostMarker, action: SpiralLivePostAction, body: String) {
        runCatchingExceptions { artifacts.livePostMarkerContent(marker, action, body, draft.threadRoot.value) }
            .mapCatchingExceptions { content -> thread.spiral.events.sendRaw(ROOM_MESSAGE, content).getOrThrow() }
            .onFailure { Timber.w("A generation thread's live-post marker couldn't be sent: ${it.sendLogDescription}") }
    }

    private fun Throwable.outcome(): SpiralDraftOutcome {
        if (this is CancellationException) throw this
        return when {
            this is SpiralAppPublishException.TooLarge -> SpiralDraftOutcome.TooLarge
            this is SpiralAppPublishException.ContentTooLarge -> SpiralDraftOutcome.PublishTooLarge
            this is SpiralAppPublishException.EditRefused -> refusal.outcome()
            this is SpiralAppPublishException.Send && cause is SpiralSendNotNowException -> SpiralDraftOutcome.NotNow
            else -> SpiralDraftOutcome.Failed
        }
    }

    /** What the person is told when the SDK built no edit (the SDK's refusal, decided in Rust; only the words are the app's). */
    private fun SpiralPostEditRefusal.outcome(): SpiralDraftOutcome = when (this) {
        SpiralPostEditRefusal.TooLarge -> SpiralDraftOutcome.NotUpdated(SpiralUpdateRefusal.TooLarge)
        SpiralPostEditRefusal.Redacted, SpiralPostEditRefusal.NotFound -> SpiralDraftOutcome.NotUpdated(SpiralUpdateRefusal.Gone)
        SpiralPostEditRefusal.NotAuthor,
        SpiralPostEditRefusal.NotAPost,
        SpiralPostEditRefusal.NotEditable,
        SpiralPostEditRefusal.InvalidEventId -> SpiralDraftOutcome.NotUpdated(SpiralUpdateRefusal.NotUpdatable)
        // A read with no answer is never an answer about the post
        SpiralPostEditRefusal.ReadFailed -> SpiralDraftOutcome.NotUpdated(SpiralUpdateRefusal.TryAgain)
    }

    private companion object {
        const val ROOM_MESSAGE = "m.room.message"
    }
}
