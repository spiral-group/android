/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.voice

import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.element.android.features.spiralcall.core.VoiceFrame
import io.element.android.features.spiralcall.core.VoiceMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext

/** What a drawing draws now. */
internal data class VoicePicture(
    val frame: VoiceFrame,
    val look: VoiceLook = VoiceLook(),
) {
    /** Nothing bends or travels: only its strength follows whether somebody speaks. */
    val isStill: Boolean get() = look.isStill

    /** One layer, no flutter. */
    val isSaving: Boolean get() = look.isSaving

    companion object {
        val REST = VoicePicture(VoiceFrame.REST)
    }
}

/** How one kind of drawing moves. */
internal data class VoicePace(
    /** How fast its pattern travels at full voice, a second. */
    val speechSpeed: Double,
    /** At most so many frames a second, whatever the screen can; half of it with the battery saver or without animations. */
    val framesPerSecond: Int = 60,
)

/**
 * Draws [draw] behind the content, moved by the voice of [userId], or by the call's loudest when null (iOS's `TimelineView` over
 * `NativeCallVoiceMotion`). Only the draw phase runs, in a layer of its own: nothing is composed or laid out anew for a frame.
 *
 * Frames run while a voice moves the picture. Once silence has settled there are none, until [voices] hears one ([CallVoices.awaitVoice]).
 * Nothing at all runs while the screen isn't started, nor without [voices].
 */
internal fun Modifier.voiceDrawing(voices: CallVoices?, userId: String?, pace: VoicePace, draw: DrawScope.(VoicePicture) -> Unit): Modifier =
    graphicsLayer().then(VoiceDrawingElement(voices, userId, pace, draw))

private data class VoiceDrawingElement(
    private val voices: CallVoices?,
    private val userId: String?,
    private val pace: VoicePace,
    private val draw: DrawScope.(VoicePicture) -> Unit,
) : ModifierNodeElement<VoiceDrawingNode>() {
    override fun create() = VoiceDrawingNode(voices, userId, pace, draw)

    override fun update(node: VoiceDrawingNode) = node.update(voices, userId, pace, draw)

    override fun InspectorInfo.inspectableProperties() {
        name = "voiceDrawing"
    }
}

private class VoiceDrawingNode(
    private var voices: CallVoices?,
    private var userId: String?,
    private var pace: VoicePace,
    private var draw: DrawScope.(VoicePicture) -> Unit,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private var motion = VoiceMotion(speechSpeed = pace.speechSpeed)
    private var picture = VoicePicture.REST
    private var following: Job? = null
    private var drawnAt = Long.MIN_VALUE

    /** [update] says itself what is drawn anew. */
    override val shouldAutoInvalidate = false

    override fun ContentDrawScope.draw() {
        draw(picture)
        drawContent()
    }

    override fun onAttach() = follow()

    /** Somebody else's voice, or another call's, starts from the rest; anything else is a new look of the same motion. */
    fun update(voices: CallVoices?, userId: String?, pace: VoicePace, draw: DrawScope.(VoicePicture) -> Unit) {
        val isSameVoice = voices === this.voices && userId == this.userId && pace == this.pace
        this.voices = voices
        this.userId = userId
        this.pace = pace
        this.draw = draw
        if (!isSameVoice) {
            motion = VoiceMotion(speechSpeed = pace.speechSpeed)
            picture = VoicePicture.REST
            // Else once it is attached
            if (isAttached) follow()
        }
        invalidateDraw()
    }

    private fun follow() {
        following?.cancel()
        val voices = voices ?: return
        val lifecycle = currentValueOf(LocalLifecycleOwner).lifecycle
        following = coroutineScope.launch {
            lifecycle.currentStateFlow
                .map { it.isAtLeast(Lifecycle.State.STARTED) }
                .distinctUntilChanged()
                .collectLatest { isShown -> if (isShown) run(voices) }
        }
    }

    private suspend fun run(voices: CallVoices) {
        // Away for a while is no gap in the motion
        if (!motion.isAtRest) motion = motion.woken()
        val context = currentCoroutineContext()
        while (true) {
            // The face may have gone with the frame that was waited for
            context.ensureActive()
            show(voices, context)
            if (motion.isAtRest) {
                if (voices.awaitVoice(userId, picture.look)) motion = motion.woken()
            } else {
                withFrameNanos { now -> if (isAttached) nextFrame(now, voices, context) }
            }
        }
    }

    private fun nextFrame(now: Long, voices: CallVoices, context: CoroutineContext) {
        val rate = if (picture.isStill || picture.isSaving) minOf(pace.framesPerSecond, SAVING_FRAMES_PER_SECOND) else pace.framesPerSecond
        // Every whole number of the screen's own frames, so that they come evenly at 60, 90 and 120 Hz
        if (drawnAt != Long.MIN_VALUE && now - drawnAt in 0 until NANOS / rate * 9 / 10) return
        drawnAt = now
        motion = motion.next(now.toDouble() / NANOS, voices.levelOf(userId), isSpeakingOnly = picture.isStill)
        show(voices, context)
    }

    /** Draws only what isn't on the screen already. */
    private fun show(voices: CallVoices, context: CoroutineContext) {
        val next = VoicePicture(motion.frame, voices.look(context))
        if (next == picture) return
        picture = next
        invalidateDraw()
    }

    private companion object {
        const val NANOS = 1_000_000_000L
        const val SAVING_FRAMES_PER_SECOND = 30
    }
}
