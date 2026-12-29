/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import kotlinx.coroutines.flow.StateFlow

/**
 * One timeline's live posts (W9 § 4.1, § 8.9): made by the timeline's screen (room, thread, pinned) and closed when it goes, so no post
 * outlives the timeline it ran in. The list's rows draw [Post]; everything else is the timeline's own.
 */
interface SpiralPostTimeline {
    /**
     * A post's row: the app's surface at the size [modifier] gives, under [cover], which the row shows until the app is ready and fades out
     * then. The size never changes with the app's state, so nothing in the list moves. While the app shows, a disc in its top end corner
     * opens it full screen ([expand]). A finger held still on the app for half a second is the message's long press, [onLongClick] (its
     * actions), as on iOS; the app still has every touch of it.
     */
    @Composable
    fun Post(post: SpiralPostRef, modifier: Modifier, onLongClick: (() -> Unit)?, cover: @Composable (SpiralPostCover) -> Unit)

    /**
     * Opens [post] full screen (W9 § 4.8): its running app moves into the viewer, never restarted. Only a post whose app shows in its row
     * opens; anything else is left as it is.
     */
    fun expand(post: SpiralPostRef)

    /**
     * The viewer over the whole timeline screen while a post is open full screen: drawn last by the screen, above everything else of it.
     * Back or ✕ hands the app back to its row. [over] (what the screen shows of interactive posts over itself, the room's line about
     * refused moves among it) is drawn above it, and alone while no post is open; inside the viewer's keyboard focus, so Tab goes from the
     * post into the line's «Review» and close and back. It stays the same content as a post opens or closes.
     */
    @Composable
    fun Viewer(over: @Composable () -> Unit)

    /** Whether a post is open full screen: the screen's own content under the viewer is then out of a screen reader's reach. */
    val isViewerOpen: StateFlow<Boolean>

    /**
     * The reader tapped a post that waits for a slot ([SpiralPostCover.waitsForTap], W9 § 8.7): the least seen app gives way whatever the
     * margin and this one starts at once. The tap is ours, not the post's.
     */
    fun tapToOpen(post: SpiralPostRef)

    /** The reader's Retry on a post that failed ([SpiralPostCover.failure]): it starts now, past its back-off. */
    fun retry(post: SpiralPostRef)

    /** Another screen is over this timeline, or it is back (W9 § 4.5.7): covered, every app stops and the pool is drained. */
    fun setCovered(covered: Boolean)

    /** Leaving the timeline (W9 § 4.5.11). */
    fun close()

    /** Makes a timeline that runs at most [Cap] posts at once: every caller says which, so none falls back to the other. */
    fun interface Factory {
        fun create(cap: Cap): SpiralPostTimeline
    }

    /** How many posts a timeline runs at once. */
    enum class Cap {
        /** As many as the phone's budget: a room's rows, a thread, the pinned list. A row that leaves keeps its app while there is room. */
        Phone,

        /** One: the catalogue's page, where leaving a page stops its post (I7 § 1.4, W9 § 9: «one live card at a time»). */
        One,
    }
}

/**
 * The post a row shows: its event, the artifact it runs, the runtime it was written for; its sender and title, which the viewer names
 * (the sender, never the post's own title, for a post somebody sent: W9 § 4.8). A draft's preview is a post too: its event is the draft's,
 * its sender the agent that wrote it.
 *
 * [isRehearsal]: a catalogue template tried on its page before it is sent (I7 § 1.4, iOS `SpiralAppExpandedView(isRehearsal:)`), whose
 * code is a [SpiralPostCode.Preview]. Its viewer is named by the template, has no sender and no line under it, and keeps the page's «Try
 * it — nothing is sent»: our own catalogue's code, which nobody sent.
 *
 * [cameInClear]: its event reached this device without encryption. It runs only while Rust's answer with the room's encryption is «opens»;
 * the timeline stops it, and closes its viewer, once the room is encrypted (rings-and-clear-posts-1.0.5 § B3).
 */
@Immutable
data class SpiralPostRef(
    val eventId: EventId,
    val sha256: String,
    val code: SpiralPostCode,
    val runtime: String,
    val senderId: UserId,
    val title: String,
    val isRehearsal: Boolean = false,
    val cameInClear: Boolean = false,
)

/** Where a post's code comes from, and so what kind of session it plays in. */
@Immutable
sealed interface SpiralPostCode {
    /** A post in a room: the file of its event, fetched and verified against its digest. Its session is the room's post's. */
    data class Remote(val source: MediaSource) : SpiralPostCode

    /**
     * A draft's code, already opened on the phone under its claimed digest (I6 § 2.5.5). It plays in a preview session (I6 § 2.9): its
     * writes stay on the phone, its people are those of the room it would land in, as [landing] says when the app asks. Equal only to
     * itself: a row keeps one for as long as its draft and verdict stay the same.
     */
    class Preview(val artifact: SpiralAppArtifact, val landing: SpiralPreviewLanding) : SpiralPostCode {
        override fun toString(): String = "Preview(${artifact.digest})"
    }
}

/**
 * The room a draft's post would land in (I6 § 2.5): the live post's room when it updates one, else the publish room, as the posts crate
 * answers. A failure when its thread can't be read now: never "nobody".
 */
fun interface SpiralPreviewLanding {
    suspend fun roomId(): Result<RoomId>
}

/**
 * What a post's cover shows (W9 § 4.3).
 *
 * @property isShown the app isn't showing in this row: the card, or [picture].
 * @property isLoading the app is being started; a spinner may follow after 300 ms.
 * @property failure why its last start failed, until a start works; the card says so, with Retry.
 * @property needsNewerApp it was written for a runtime this build doesn't carry.
 * @property waitsForTap it is in sight but every slot runs a post the reader sees as much: «Tap to open» (W9 § 8.7).
 * @property picture the app as it last looked, while it doesn't show.
 */
@Immutable
data class SpiralPostCover(
    val isShown: Boolean = true,
    val isLoading: Boolean = false,
    val failure: SpiralPostFailure? = null,
    val needsNewerApp: Boolean = false,
    val waitsForTap: Boolean = false,
    val picture: ImageBitmap? = null,
)

/** Why a live post's start failed (W9 § 4.10; iOS `SpiralAppSlot.Failure`). All but [FileGone] offer Retry. */
enum class SpiralPostFailure {
    /** Its code couldn't be had, or the runtime didn't take it: «Couldn't start this post». */
    FailedToStart,

    /**
     * Something a moment may cure: its state couldn't be read, the system took its page twice before it started, its starts kept being
     * lost, or `:posts` couldn't be bound or prepared this time: «Couldn't open this post right now. Try again».
     */
    Temporary,

    /** The server no longer has its file (D10): «This post can't be opened.», as a draft's gone file, and no Retry, which can't bring it back. */
    FileGone,
    ;

    /** Whether the card offers Retry for it. */
    val offersRetry: Boolean get() = this != FileGone
}

/** The timeline the rows below it belong to; none where posts only show their card (previews, a screen without a timeline). */
val LocalSpiralPostTimeline = staticCompositionLocalOf<SpiralPostTimeline?> { null }

/**
 * Whether the timeline the rows below it belong to is selecting messages: a screen reader's finger then selects the row, and never
 * explores a post's own nodes.
 */
val LocalSpiralPostSelecting = compositionLocalOf { false }

/**
 * Where a timeline's list shows in the window, in pixels, as its last layout put it: a post's row reads it when a field of its post asks
 * for the keyboard, to tell whether the field can stay in sight above the keyboard (a room in landscape keeps no room for a row). Written by
 * the list's layout and read on the main thread; nothing is drawn from it, so it is no state.
 */
interface SpiralPostListPlace {
    val top: Int
    val bottom: Int

    /** Laid out with a height. */
    val isKnown: Boolean get() = bottom > top
}

/** The list place its layout writes ([SpiralPostListPlace]); rows only read it. */
class MutableSpiralPostListPlace : SpiralPostListPlace {
    override var top = 0
    override var bottom = 0
}

/** The place of the list the rows below it are in; none outside a room's timeline, where a row decides as it always did. */
@Suppress("CompositionLocalAllowlist") // Set once by the room's chat background; upstream's timeline passes nothing down to its rows
val LocalSpiralPostListPlace = staticCompositionLocalOf<SpiralPostListPlace?> { null }
