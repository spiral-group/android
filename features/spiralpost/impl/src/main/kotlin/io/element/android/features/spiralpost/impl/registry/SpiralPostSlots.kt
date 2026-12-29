/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.registry

import io.element.android.features.spiralpost.api.SpiralAppPostSession
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralPostFailure
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.ipc.SpiralGoneReason
import io.element.android.features.spiralpost.host.ipc.SpiralMountOutcome
import io.element.android.features.spiralpost.host.ipc.SpiralPostField
import io.element.android.features.spiralpost.host.ipc.SpiralPostHover
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouch
import io.element.android.features.spiralpost.host.ipc.SpiralRevealOutcome
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The registry's door to `:posts` (W9 § 8.1): its slots, each one window with one WebView there. The app's is the relay over Binder
 * ([SpiralPostSlotBroker]); tests use a fake, so every lifecycle rule is proved without a WebView. Every call is the main thread's.
 */
interface SpiralPostSlots {
    /** `:posts`' state: a mount is asked for only while [SpiralPostsRelay.State.Live]. */
    val state: StateFlow<SpiralPostsRelay.State>

    /** A slot's app went away; the registry decides whether to mount again. */
    val gone: Flow<Pair<Int, SpiralGoneReason>>

    /** What the slots' pages say of the person's input (claims, the keyboard), in this timeline's slot numbers. */
    val inputs: Flow<SpiralPostsRelay.Input>

    /** The slot's newest surface package (opaque here); every [open] of a slot sends a fresh one, which one row consumes. */
    fun surface(slot: Int): StateFlow<Any?>

    /** Binds `:posts`, for the first user. */
    fun connect()

    fun disconnect()

    /** `:posts` failed for a reason a moment may cure ([SpiralPostsRelay.State.NotLive.isTransient]): bind it again now (Retry). */
    fun retry()

    /** Whether a closed slot could open now: the phone's budget is shared by every timeline that is open (a room and its thread). */
    fun canOpen(): Boolean

    /**
     * Opens [slot] in [window], or moves it there: a fresh surface package follows, whichever it was. False when it couldn't open, every
     * slot of the phone's budget being another timeline's.
     */
    fun open(slot: Int, window: SpiralPostWindow): Boolean

    fun resize(slot: Int, width: Int, height: Int)

    /** Its WebView paused (never `pauseTimers()`) or resumed. */
    fun setVisible(slot: Int, visible: Boolean)

    /**
     * Which of the slot's pixel rows its place shows ([shown]; `null`: all of them), the rest under the room's bar or past the list's end:
     * a screen reader in its app keeps to them.
     */
    fun setShown(slot: Int, shown: IntRange?)

    /**
     * Tells the slot's app where it shows (W9 § 3.1, § 8.8): full screen ([isExpanded]) or in its row, with the phone's text size again, as
     * iOS looks at the setting again when its viewer opens. Nothing when no app is mounted there.
     */
    fun setViewport(slot: Int, isExpanded: Boolean, textScale: Float)

    suspend fun mount(slot: Int, binding: SpiralPostsRelay.Binding): SpiralMountOutcome

    fun unmount(slot: Int)

    /**
     * The slot's app is back in a row of [width] × [height] pixels (W9 § 4.5.1, § 8.9): whether its page laid out there and drew, said
     * nothing in time (silent), or no app is mounted there any more.
     */
    suspend fun reveal(slot: Int, width: Int, height: Int): SpiralRevealOutcome

    /** Forwards a touch to the slot's app (AD68 (1)); whether it went: never to a slot whose app hasn't drawn. */
    fun touch(slot: Int, touch: SpiralPostTouch): Boolean

    /** Forwards a screen reader's exploring finger to the slot's app, as [touch] does a touch; whether it went. Never a touch. */
    fun hover(slot: Int, hover: SpiralPostHover): Boolean

    /** BACK while the slot's page held the keyboard: it goes. */
    fun blur(slot: Int)

    /** The answer to the slot's [SpiralPostsRelay.Input.Field]: its row is placed, so the keyboard may open for the page's field. */
    fun keyboard(slot: Int)

    /** A surface package no row took: let go now rather than when it is collected. */
    fun discard(surface: Any)

    /** Destroys the slot's WebView and window. */
    fun close(slot: Int)

    /**
     * A stand-in picture of what [slot] draws, at most [maxWidth] pixels wide, already checked not blank (W9 § 4.7); none when it can't
     * be taken in time. Opaque here, a `Bitmap` in the app.
     */
    suspend fun picture(slot: Int, maxWidth: Int): Any?
}

/**
 * A row's window as `:posts` needs it (`SpiralPostOpen`): the display, the row's size in pixels, the theme and the host token of the
 * row's `SurfaceView` (opaque here, an `IBinder` in the app).
 */
data class SpiralPostWindow(val displayId: Int, val width: Int, val height: Int, val isDark: Boolean, val ground: Int, val hostToken: Any?)

/** What the registry needs of a post: which artifact it runs, from where, and for which runtime; its title, which its page is named by. */
data class SpiralPostSource(val eventId: EventId, val sha256: String, val code: SpiralPostCode, val runtime: String, val title: String = "") {
    /** A draft's preview (I6 § 2.9): its own session, its code already in hand, and a bounded number of starts. */
    val preview: SpiralPostCode.Preview? get() = code as? SpiralPostCode.Preview
}

/**
 * A post's row in the list, or its full-screen viewer, as the registry sees it: where a slot opens, and where its surface goes. The row
 * reports its place ([SpiralPostRegistry.moved], [SpiralPostRegistry.viewerMoved]); the registry alone puts a slot's surface in it or takes
 * it out.
 */
interface SpiralPostRow {
    /** The row's window now; none while it isn't attached or has no size. */
    val window: SpiralPostWindow?

    /** Shows [surface] (a slot's package) in the row, behind its cover. */
    fun present(surface: Any)

    /** Takes whatever surface the row shows out of it. */
    fun clear()

    /** Plays the app's `ui.haptic` from where it shows (W9 § 8.8). */
    fun haptic(strength: SpiralHapticStrength)

    /**
     * The app's page keeps the gesture that went down at [downTime] (AD68 (1)): the row holds the list still for the rest of it, if that
     * gesture is still going on and began on this row; otherwise nothing.
     */
    fun claim(downTime: Long)

    /**
     * The app's page holds the keyboard ([keep]) or let it go: while it does, the row keeps itself in sight as the keyboard opens or the
     * window resizes, as a field of the app's own would, rather than slide out of the list under the keyboard.
     */
    fun keepInSight(keep: Boolean)

    /**
     * The app's page took a tap into [field] (in the row's pixels, inside it) and waits for the keyboard. The keyboard moves the list up
     * at once as it opens, so the row first scrolls where the field stays in sight once it has, then says [placed]; a viewer, which no list
     * moves, says so at once. Each call replaces the last one's wait.
     */
    fun placeFor(field: SpiralPostField, placed: () -> Unit)

    /**
     * Whether [field] (in the row's pixels, inside it) can stay in sight here once the keyboard is open: a row measures the room its list
     * keeps above the keyboard (a room in landscape keeps none for a row); a viewer, which the keyboard only shortens, always can.
     */
    fun fitsAboveKeyboard(field: SpiralPostField): Boolean

    /** A screen reader moved to [place] (in the row's pixels, inside it), which the list hides: the list brings it into sight. */
    fun bringIntoSight(place: SpiralPostField)

    /**
     * A screen reader's double-tap reached one of the app's fields: the app's window takes the input, as after a tap on it, so the keyboard
     * the field asks for next can open.
     */
    fun takeInput()

    /**
     * Whether the app's window has the input now (the row's surface holds the focus, after a tap on the post or a double-tap into a field):
     * a hardware key reaches the app's page then, and its activation is the reader's touch.
     */
    val hasInput: Boolean
}

/**
 * What a post's row shows (W9 § 4.3).
 *
 * @property phase where its app is.
 * @property failure why its last start failed; kept through the next tries, until one works.
 * @property needsNewerApp it was written for a runtime this build doesn't carry.
 * @property waitsForTap in sight, and no app would give way to it unless the reader asks (W9 § 8.7, «Tap to open»).
 * @property picture the app as it last looked (opaque here, a `Bitmap` in the app).
 * @property isExpanded its app is in the full-screen viewer (W9 § 4.8): [phase] says where it is there, and its row shows its cover.
 * @property viewerPicture the app as it last looked full screen, while the viewer is open: the viewer's stand-in until the app draws there
 *   again. Never the row's: a row shows only a picture of itself.
 */
data class SpiralPostLiveState(
    val phase: Phase,
    val failure: SpiralPostFailure?,
    val needsNewerApp: Boolean,
    val waitsForTap: Boolean,
    val picture: Any?,
    val isExpanded: Boolean,
    val viewerPicture: Any?,
) {
    companion object {
        /** Its card, nothing known against it. */
        val Initial = SpiralPostLiveState(
            phase = Phase.Waiting,
            failure = null,
            needsNewerApp = false,
            waitsForTap = false,
            picture = null,
            isExpanded = false,
            viewerPicture = null,
        )
    }

    enum class Phase {
        /** The card, or the picture. */
        Waiting,

        /** Being started: the card, a spinner after 300 ms. */
        Loading,

        /** The app shows in this row: the cover lifts. */
        Ready,

        /** The app runs but is not in this row: the picture or the card. */
        Away,
    }
}

/** Makes a draft's preview session (I6 § 2.9): the registry's own, never a room post's. */
fun interface SpiralPreviewSessions {
    fun create(preview: SpiralPostCode.Preview): SpiralAppPostSession
}
