/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import androidx.compose.material3.SnackbarDuration
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralpost.api.SpiralPostMovesPaused
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The room's line when encryption refused a post's move (`docs/DESIGNS/posts-moves-simplified.md`, SDK spiral.28): «Your moves in this
 * chat are paused by a security change.» with one action, «Review». It names the room, never the move.
 *
 * Shown on every refused move, one at a time per room: while the line is up or waiting its turn, a new refusal takes its place as the one
 * «Review» opens, and no second line queues behind it. Nothing is compared and nothing is remembered once it went. Only while a screen of
 * the room shows it ([shown]): the room's, a thread's or its pinned list; anywhere else it would point at a room not on screen, and a line
 * still waiting when the last of them closes is dropped.
 *
 * The line has a queue of its own ([dispatcher]), shown by those screens over everything they show, a post open full screen included
 * ([SpiralPostHosts.Overlays]): the room's snackbar sits under the viewer, out of sight and out of a screen reader's reach.
 *
 * «Review» opens Element's resolve sheet for that refusal's users and devices through the path a draft's refused send takes
 * ([SpiralRefusalPrompts], [SpiralPostMovesPaused.review]). `CrossVerificationRequired` has no sheet: «Review» asks for Element's own
 * verification of this session ([SpiralSessionVerificationAsks]), which the room's flow opens. A review that failed (a user not set aside,
 * a sheet that couldn't be shown or named nobody) says the generic error on the same queue.
 *
 * With a close, always; and with TalkBack on ([isScreenReaderOn]) it stays until «Review» or the close, as a screen reader user may reach
 * it after any timeout would have taken it (iOS shows a room banner for the same reason: its toasts can't be reached by VoiceOver).
 * Without TalkBack it is a long one, and Material's own accessibility timeout lengthens it for other services.
 */
@SingleIn(RoomScope::class)
@Inject
class SpiralPostMovesLine(
    private val room: BaseRoom,
    private val movesPaused: SpiralPostMovesPaused,
    private val prompts: SpiralRefusalPrompts,
    private val verification: SpiralSessionVerificationAsks,
) {
    /** The line's own queue, at most the one line. */
    val dispatcher = SnackbarDispatcher()

    // Under `this`
    private var screens = 0
    private var line: SnackbarMessage? = null
    private var error: SnackbarMessage? = null
    private var latest: SpiralRawSendException? = null

    @Volatile
    private var onScreen: SnackbarMessage? = null

    /** TalkBack, as the room's screen last saw it. */
    @Volatile
    var isScreenReaderOn: Boolean = false

    init {
        room.roomCoroutineScope.launch { dispatcher.snackbarMessage.collect { onScreen = it } }
        room.roomCoroutineScope.launch { movesPaused.refusals.collect(::refused) }
    }

    /** A screen of the room shows its overlays until it closes what this returns; with the last one gone, a line still waiting goes. */
    fun shown(): AutoCloseable {
        synchronized(this) { screens++ }
        return AutoCloseable {
            synchronized(this) {
                screens--
                if (screens > 0) return@AutoCloseable
                // At most one of ours waits: the line or a review's error, never both. Waiting, it is the head; a line may also wait behind an
                // error already on screen, which the going screen clears first. Either way one clear here leaves nothing behind
                val waiting = listOfNotNull(line, error).firstOrNull { !it.isDisplayed.get() } ?: return@AutoCloseable
                line = null
                error = null
                if (!waiting.isDisplayed.getAndSet(true)) dispatcher.clear()
            }
        }
    }

    /** A move refused for encryption: the line, or the one up or waiting now opens [refusal]. */
    fun refused(refusal: SpiralRawSendException) {
        synchronized(this) {
            if (screens <= 0) {
                Timber.i("A post's move was refused with no screen of its room shown; no line")
                return
            }
            latest = refusal
            if (line?.isLive() == true) return
            // A review's error not shown yet gives way to the line, which says more and opens «Review» again; waiting, it is the head
            error?.takeIf { !it.isDisplayed.getAndSet(true) }?.let { dispatcher.clear() }
            error = null
            SnackbarMessage(
                messageResId = SpiralStrings.screen_room_spiral_post_moves_paused,
                duration = if (isScreenReaderOn) SnackbarDuration.Indefinite else SnackbarDuration.Long,
                actionResId = SpiralStrings.screen_room_spiral_post_moves_paused_review,
                action = ::review,
                withDismissAction = true,
            ).also {
                line = it
                dispatcher.post(it)
            }
        }
    }

    /** «Review» on the line: the newest refusal it stands for. */
    fun review() {
        val refusal = synchronized(this) { latest.also { line = null } } ?: return
        if (refusal is SpiralRawSendException.CrossVerificationRequired) {
            verification.ask()
            return
        }
        room.roomCoroutineScope.launch {
            // Nobody could be set aside, or the sheet couldn't be shown or name anyone: the person decided nothing, and is told
            movesPaused.review(refusal, prompts).onFailure { failed() }
        }
    }

    /** The generic error, on the line's own queue: over a post open full screen too, where the room's snackbar can't be seen. */
    private fun failed() {
        synchronized(this) {
            if (screens <= 0) {
                Timber.i("A move's review failed with no screen of its room shown; no line")
                return
            }
            // A newer line up or waiting says more, with its «Review»: no error behind it
            if (line?.isLive() == true) return
            SnackbarMessage(messageResId = CommonStrings.error_unknown).also {
                error = it
                dispatcher.post(it)
            }
        }
    }

    // Up, or waiting its turn: not yet shown, or the one shown now
    private fun SnackbarMessage.isLive() = !isDisplayed.get() || onScreen?.id == id
}
