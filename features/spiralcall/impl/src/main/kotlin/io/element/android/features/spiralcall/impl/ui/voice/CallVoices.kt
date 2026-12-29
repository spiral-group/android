/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.voice

import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalContext
import io.element.android.features.spiralcall.core.CallVoiceLevels
import io.element.android.features.spiralcall.core.VoiceLoudness
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlin.coroutines.CoroutineContext

/** The voices of the call shown, for its drawings; null where there is no call (previews and snapshots), which shows them at rest. */
@Suppress("CompositionLocalAllowlist") // The drawings stand under layers of the call's screen that know nothing of a voice (as iOS's environment value)
internal val LocalCallVoices = staticCompositionLocalOf<CallVoices?> { null }

/**
 * Gives the drawings in [content] the voices of the call shown. Once at the top of what shows a call: its screen, or its bar. [levels] stays
 * the same object for as long as it is the same call (`CallRegistry.voiceLevelsOf`, remembered by the call's id); another one, and every
 * drawing starts from its rest.
 */
@Composable
internal fun ProvideCallVoices(levels: CallVoiceLevels, content: @Composable () -> Unit) {
    val power = LocalContext.current.getSystemService(PowerManager::class.java)
    val voices = remember(levels, power) { CallVoices(levels, isPowerSaving = { power?.isPowerSaveMode == true }) }
    LaunchedEffect(voices) { voices.listenForAll() }
    CompositionLocalProvider(LocalCallVoices provides voices, content = content)
}

/** How the phone wants the drawings. */
internal data class VoiceLook(
    /** The person removed animations. */
    val isStill: Boolean = false,
    /** The battery saver is on. */
    val isSaving: Boolean = false,
)

/**
 * The voices of one call and one ear for all of its drawings at rest: however many faces are silent, one look at their levels ten times a
 * second, and none while no drawing rests or none is shown. On the main thread only.
 */
internal class CallVoices(
    private val levels: CallVoiceLevels,
    private val isPowerSaving: () -> Boolean = { false },
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private class Resting(val userId: String?, val shown: VoiceLook) {
        val answer = CompletableDeferred<Boolean>()
    }

    private val resting = mutableListOf<Resting>()
    private val isAnyResting = MutableStateFlow(false)
    private var look = VoiceLook()
    private var savingReadAt: Long? = null

    /** How loud [userId] is at this moment, or whoever is the loudest of the call when null. */
    fun levelOf(userId: String?): Double = if (userId == null) levels.loudest else levels.levelOf(userId)

    /** [context] knows whether animations are on. The battery saver is asked of the system once a second at most. */
    fun look(context: CoroutineContext): VoiceLook {
        val now = nanoTime()
        val isSavingKnown = savingReadAt?.let { now - it in 0 until SAVING_KNOWN_NS } == true
        if (!isSavingKnown) savingReadAt = now
        look = VoiceLook(
            isStill = context[MotionDurationScale]?.scaleFactor == 0f,
            isSaving = if (isSavingKnown) look.isSaving else isPowerSaving(),
        )
        return look
    }

    /** Rests until the voice of [userId], or anybody's, is there: true. False when only the [look] isn't [shown] any more, to be drawn at rest. */
    suspend fun awaitVoice(userId: String?, shown: VoiceLook): Boolean {
        val one = Resting(userId, shown)
        resting += one
        isAnyResting.value = true
        try {
            return one.answer.await()
        } finally {
            resting -= one
            isAnyResting.value = resting.isNotEmpty()
        }
    }

    /** The one loop, for as long as the call is shown. */
    suspend fun listenForAll() {
        isAnyResting.collectLatest { isAny ->
            val context = currentCoroutineContext()
            while (isAny) {
                delay(LOOK_EVERY_MS)
                val look = look(context)
                for (one in resting.toList()) {
                    when {
                        levelOf(one.userId) > VoiceLoudness.SILENCE_AMPLITUDE -> one.answer.complete(true)
                        one.shown != look -> one.answer.complete(false)
                    }
                }
            }
        }
    }

    private companion object {
        const val LOOK_EVERY_MS = 100L
        const val SAVING_KNOWN_NS = 1_000_000_000L
    }
}
