/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPublishDestination
import io.element.android.libraries.matrix.api.timeline.item.event.InteractiveDraftCode

/**
 * A draft of a post this server's agent wrote into a generation thread (`com.spiral.app.draft`, I6 § 2.5), as its card needs it.
 *
 * @property eventId the draft's event in the thread.
 * @property threadRoot the generation thread's root.
 * @property sender the agent that wrote it.
 * @property title the post's title, as the agent named it.
 * @property aspect the post's shape on a card, as its manifest says.
 * @property code where the post's code is: in the event (drafts written before 1.0.5) or in the encrypted file the agent uploaded.
 * @property sha256 the digest the agent claims for the packed container.
 * @property targetRoomId the room the post is for, as the agent wrote it: Rust decides whether it counts.
 * @property version the draft's number in its thread, when the agent wrote one.
 * @property cameInClear the draft's event reached this device without encryption: whether it may go is Rust's answer with the room's
 *   encryption (rings-and-clear-posts-1.0.5 § B2).
 */
data class SpiralDraft(
    val eventId: EventId,
    val threadRoot: EventId,
    val sender: UserId,
    val title: String,
    val aspect: String,
    val code: InteractiveDraftCode,
    val sha256: String,
    val targetRoomId: String?,
    val version: Long?,
    val cameInClear: Boolean = false,
) {
    // The title and the code are what the agent wrote for the person: kept out of logs
    override fun toString(): String = "SpiralDraft($eventId, v$version)"
}

/**
 * Whether a draft can go, as the posts crate answers: a draft in its event packed (`spiral_post_pack_template`), a draft in a file read
 * through the SDK's bounded fetch and made a post of as those bytes (`spiral_post_from_draft`); either then opened under its claim.
 */
sealed interface SpiralDraftVerdict {
    /** Packed and opened under the claimed digest: [packed] is what Send publishes, [artifact] what the preview plays. */
    class Sendable(val packed: SpiralPackedPost, val artifact: SpiralAppArtifact) : SpiralDraftVerdict {
        override fun toString(): String = "Sendable(${artifact.digest})"
    }

    /** Past what any reader opens. */
    data object TooLarge : SpiralDraftVerdict

    /** Any other refusal: its code and its digest don't agree, or it doesn't pack. */
    data object BadDigest : SpiralDraftVerdict

    /** The SDK itself failed: no answer about the draft, so it doesn't go. */
    data object Failed : SpiralDraftVerdict

    /** The server no longer has the draft's file: nothing to open or publish, and no retry brings it back. */
    data object FileGone : SpiralDraftVerdict

    /** The draft's file couldn't be read now (the network, the server): another read may get it. Never «nothing there». */
    data object Unavailable : SpiralDraftVerdict
}

/**
 * Every draft's verdict, worked out once per event, digest and file, off the main thread: it reads and hashes up to 2 MiB. A verdict that
 * may change ([SpiralDraftVerdict.Failed], [SpiralDraftVerdict.Unavailable]) is worked out again when asked again. One per session.
 */
interface SpiralDraftVerdicts {
    suspend fun verdict(draft: SpiralDraft): SpiralDraftVerdict

    /**
     * The draft's code, as «Code» shows it: the event's, or the source of the container its file was read as (the one its card previews
     * and Send publishes), read now when it isn't yet. None when that file can't be read or doesn't open.
     */
    suspend fun code(draft: SpiralDraft): String?
}

/** Send, Update the post, and Publish as new, from a generation thread (I6 § 2.6, § 2.7). One per session. */
interface SpiralDraftPublishing {
    /**
     * The newest of the person's own live-post markers in [draft]'s thread in [thread] (the DM), read from the server for that draft: the
     * post «Update the post» replaces, none when the thread holds none. Rust orders and reads it (`Room.spiralPostLivePost`); it fails with
     * a [io.element.android.libraries.matrix.api.spiral.posts.SpiralThreadReadException], never with none, on anything it can't vouch
     * for. It pages the thread: the caller shows that it checks.
     */
    suspend fun livePost(draft: SpiralDraft, thread: BaseRoom): Result<SpiralLivePostMarker?>

    /**
     * Where [draft] goes from its thread in [thread]: the posts crate's answer over [livePost], the thread's newest marker as [livePost]
     * read it (none for a new post, «Publish as new» included). [publishRoomId] is the catalogue's, none in I6.
     */
    fun destination(draft: SpiralDraft, thread: BaseRoom, livePost: SpiralLivePostMarker?, publishRoomId: String?): Result<SpiralPublishDestination>

    /**
     * Publishes [sendable] where [destination] says: an update of its live post, unless [asNew] or there is none, else a new post in its
     * publish room. Then the thread's marker. A room the person isn't in fails, never here.
     */
    suspend fun publish(
        draft: SpiralDraft,
        sendable: SpiralDraftVerdict.Sendable,
        thread: BaseRoom,
        destination: SpiralPublishDestination,
        asNew: Boolean,
        sheet: SpiralSendRefusalSheet?,
    ): SpiralDraftOutcome
}

sealed interface SpiralDraftOutcome {
    /**
     * @property roomId the room the post went into.
     * @property roomName that room's name, as the person sees it.
     * @property postId the new post's event.
     * @property livePost the post the thread's drafts now update, as the publish itself says: the screen keeps it as its own state.
     */
    data class Published(val roomId: RoomId, val roomName: String, val postId: EventId, val livePost: SpiralLivePostMarker) : SpiralDraftOutcome

    /**
     * @property roomId the room of the post that was updated.
     * @property roomName that room's name, as the person sees it.
     * @property livePost the post that was updated, which the thread's drafts go on updating.
     */
    data class Updated(val roomId: RoomId, val roomName: String, val livePost: SpiralLivePostMarker) : SpiralDraftOutcome

    /** Past what any reader opens: nothing was uploaded. */
    data object TooLarge : SpiralDraftOutcome

    /** The SDK built no content for a first publish, so it is too large to send (Rust's budget): nothing was sent. */
    data object PublishTooLarge : SpiralDraftOutcome

    /** The SDK built no update of the live post; [reason] says what the person is told. Nothing was sent, no marker written. */
    data class NotUpdated(val reason: SpiralUpdateRefusal) : SpiralDraftOutcome

    /** «Not now» on the resolve sheet: nothing more is said. */
    data object NotNow : SpiralDraftOutcome

    /** The room, the upload, the content or the send failed. */
    data object Failed : SpiralDraftOutcome
}

/** Why a live post wasn't updated, as the person is told (from the SDK's `SpiralPostEditRefusal`). */
enum class SpiralUpdateRefusal(
    /**
     * The thread's live post is read again: the read goes by the same rule in Rust and names no post that can't be updated, so the draft is
     * offered as a new one. Not where the read would only name the same post.
     */
    val isLivePostReadAgain: Boolean,
) {
    /** The edit wouldn't fit a homeserver's event once encrypted. */
    TooLarge(isLivePostReadAgain = false),

    /** The post was deleted, or the server has no such event. */
    Gone(isLivePostReadAgain = true),

    /** Someone else's event, no post, or no event at all: it can't be updated. */
    NotUpdatable(isLivePostReadAgain = true),

    /** The post couldn't be read now: try again. */
    TryAgain(isLivePostReadAgain = false),
}
