/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.session

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralpost.api.SpiralPostMovesPaused
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.features.spiralpost.impl.drafts.SpiralRefusalDecision
import io.element.android.features.spiralpost.impl.drafts.askPerUser
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import timber.log.Timber

/**
 * [SpiralPostMovesPaused] (SDK spiral.28): the room's refused moves, told as they come, and «Review» through the path a draft's refused
 * send takes ([askPerUser]). Nothing of a refusal is kept here: the line is shown for every refused move, and none is remembered.
 */
@SingleIn(RoomScope::class)
@ContributesBinding(RoomScope::class)
class DefaultSpiralPostMovesPaused(private val room: BaseRoom) : SpiralPostMovesPaused {
    // The newest refusal matters, an older one waiting unheard doesn't: a new line replaces the one shown
    private val refused = MutableSharedFlow<SpiralRawSendException>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val refusals: SharedFlow<SpiralRawSendException> = refused.asSharedFlow()

    /** A move of the room was refused for encryption: the room says its line. */
    fun refused(refusal: SpiralRawSendException) {
        refused.tryEmit(refusal)
    }

    override suspend fun review(refusal: SpiralRawSendException, sheet: SpiralSendRefusalSheet): Result<Unit> {
        val decision = runCatchingExceptions { askPerUser(refusal, room, sheet) }.getOrElse { SpiralRefusalDecision.Failed(it) }
        if (decision !is SpiralRefusalDecision.Failed) return Result.success(Unit)
        Timber.w("A refused move's review failed: ${decision.cause.javaClass.simpleName}")
        return Result.failure(decision.cause)
    }
}

/** Whether [this] is a refusal for encryption: what a post's write is answered `rejected` for, with the room's line (spiral.28). */
fun Throwable.isEncryptionRefusal(): Boolean = this is SpiralRawSendException.InsecureDevices ||
    this is SpiralRawSendException.IdentityViolations ||
    this is SpiralRawSendException.CrossVerificationRequired
