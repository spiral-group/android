/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.calltile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoMap
import io.element.android.features.messages.impl.timeline.di.TimelineItemEventContentKey
import io.element.android.features.messages.impl.timeline.di.TimelineItemPresenterFactory
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallTileContent
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRules
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * A call's tile as Rust says it went (1.0.5, iOS `CallNotificationRoomTimelineItem`).
 *
 * @property call Rust's answer; null when it has none (an ID that isn't one), which draws the plain ended tile.
 * @property isDm the room is a DM now: an incoming tile in a group says who rang.
 * @property isOwnRing the ring is mine, for the side a tile without an answer is drawn on.
 */
@Immutable
data class SpiralCallTileState(
    val call: SpiralCall?,
    val isDm: Boolean,
    val isOwnRing: Boolean,
)

/**
 * Asks Rust what a call's event amounts to, again when the room becomes a DM or stops being one, and once more when a ring that still
 * rings stops: Rust doesn't call back then (`spiralCallOfContent`). One timer per ringing tile on screen, gone with the tile. Rust goes by the
 * phone's clock, which can be set back meanwhile: while the answer is still a ring, the timer starts again.
 */
@AssistedInject
class SpiralCallTilePresenter(
    @Assisted private val content: SpiralCallTileContent,
    private val rules: SpiralCallRules,
    private val room: BaseRoom,
    private val clock: SystemClock,
) : Presenter<SpiralCallTileState> {
    @AssistedFactory
    fun interface Factory : TimelineItemPresenterFactory<SpiralCallTileContent, SpiralCallTileState> {
        override fun create(content: SpiralCallTileContent): SpiralCallTilePresenter
    }

    private companion object {
        /** No ring is longer (`ringing_until`): a clock set back by more is looked at again by then. */
        val MAX_RING = 90.seconds
        val ASK_AGAIN = 1.seconds
    }

    @Composable
    override fun present(): SpiralCallTileState {
        val roomInfo by room.roomInfoFlow.collectAsState()
        val isDm = roomInfo.isDm
        var ringStops by remember { mutableIntStateOf(0) }
        val call = remember(content, isDm, ringStops) {
            rules.callOf(
                sender = content.sender,
                ownUserId = room.sessionId,
                isDm = isDm,
                ringTsMillis = content.ringTsMillis,
                sendFailed = content.sendFailed,
                content = content.notify,
            )
        }
        val ringsUntil = call?.ringsUntilMillis
        if (ringsUntil != null) {
            LaunchedEffect(ringsUntil, ringStops) {
                // Just past it, so that Rust's own clock reads it as stopped; past already and still ringing, a pause, never a loop
                val left = (ringsUntil + 1 - clock.epochMillis()).milliseconds
                delay(if (left.isPositive()) left.coerceAtMost(MAX_RING) else ASK_AGAIN)
                ringStops++
            }
        }
        return SpiralCallTileState(call = call, isDm = isDm, isOwnRing = content.sender == room.sessionId)
    }
}

@BindingContainer
@ContributesTo(RoomScope::class)
interface SpiralCallTilePresenterBindingContainer {
    @Binds
    @IntoMap
    @TimelineItemEventContentKey(SpiralCallTileContent::class)
    fun bindSpiralCallTilePresenterFactory(factory: SpiralCallTilePresenter.Factory): TimelineItemPresenterFactory<*, *>
}
