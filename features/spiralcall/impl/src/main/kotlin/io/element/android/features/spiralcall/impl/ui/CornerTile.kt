/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/** A corner of the stage. */
enum class TileCorner(val isEnd: Boolean, val isBottom: Boolean) {
    TopStart(isEnd = false, isBottom = false),
    TopEnd(isEnd = true, isBottom = false),
    BottomStart(isEnd = false, isBottom = true),
    BottomEnd(isEnd = true, isBottom = true),
}

/**
 * Where the person keeps the small picture and whether they swapped the two (iOS `NativeCallDraggableTile`): the hand's, not the call's, so
 * nothing of it is sent, asked for or subscribed. Held by the screen, so that it lasts through a rotation, the floating window and back.
 */
@Stable
class CornerTileHand internal constructor(
    corner: TileCorner? = null,
    isSwapped: Boolean = false,
    private var wasPeerSeen: Boolean? = null,
    private var wasPage: Boolean = false,
) {
    /** Null until it was moved: the stage's own. */
    var corner: TileCorner? by mutableStateOf(corner)
        internal set

    /** One's own picture is the large one. */
    var isSwapped: Boolean by mutableStateOf(isSwapped)
        private set

    fun swap() {
        isSwapped = !isSwapped
    }

    /** One's own picture is the large one now: swapped, on, and somebody to be the small one. */
    internal fun isOwnLarge(state: CallScreenState): Boolean = isSwapped && canSwap(state)

    internal fun canSwap(state: CallScreenState): Boolean = state.localVideo != null && state.peer != null && !state.isOver

    /** A person who joins ends the assistant's page, and a swap made on it, whatever their camera does. */
    internal fun followPage(isPage: Boolean) {
        if (wasPage && !isPage) isSwapped = false
        wasPage = isPage
    }

    /** A swap ends when the other's picture really comes or goes: not while it flickers for less than [SETTLED] (iOS `settlePeerStage`). */
    internal suspend fun followPeer(isSeen: Boolean) {
        if (wasPeerSeen == isSeen) return
        if (wasPeerSeen != null && !isSeen) delay(SETTLED)
        if (wasPeerSeen != null) isSwapped = false
        wasPeerSeen = isSeen
    }

    internal companion object {
        val SAVER: Saver<CornerTileHand, Any> = listSaver(
            save = { listOf(it.corner?.name, it.isSwapped, it.wasPeerSeen, it.wasPage) },
            restore = { (corner, isSwapped, wasPeerSeen, wasPage) ->
                CornerTileHand(TileCorner.entries.firstOrNull { it.name == corner }, isSwapped == true, wasPeerSeen as Boolean?, wasPage == true)
            },
        )
        private val SETTLED = 3.seconds
    }
}

/** The tile of the call shown: another call's screen starts with its own. */
@Composable
internal fun rememberCornerTile(state: CallScreenState): CornerTileHand {
    val tile = rememberSaveable(state.avatarId, saver = CornerTileHand.SAVER) { CornerTileHand() }
    val isPeerSeen = state.remoteVideo != null
    LaunchedEffect(tile, isPeerSeen) { tile.followPeer(isPeerSeen) }
    val isPage = state.assistants.stage != null
    LaunchedEffect(tile, isPage) { tile.followPage(isPage) }
    return tile
}

/**
 * The small picture over the stage: a tap swaps it with the large one, a drag takes it to any corner, and it stays between the stage's edges
 * and above [coveredBelow] pixels at its foot, which something taller covers for a moment.
 *
 * To a screen reader it is a button that says what a tap does; null [onSwap]: there is nobody to swap with, and it says nothing.
 */
@Composable
internal fun CornerTile(
    state: CornerTileHand,
    /** Until it is moved. */
    home: TileCorner,
    margin: DpSize,
    description: String,
    onSwap: (() -> Unit)?,
    modifier: Modifier = Modifier,
    size: DpSize = TILE,
    coveredBelow: Int = 0,
    content: @Composable () -> Unit,
) {
    val corner by rememberUpdatedState(state.corner ?: home)
    val isRightToLeft by rememberUpdatedState(LocalLayoutDirection.current == LayoutDirection.Rtl)
    val above = if (coveredBelow > 0) coveredBelow + with(LocalDensity.current) { 8.dp.roundToPx() } else 0
    val foot by animateIntAsState(above, spring(stiffness = LANDING), label = "foot")
    val side by animateDpAsState(margin.width, spring(stiffness = LANDING), label = "side")
    val end by animateDpAsState(margin.height, spring(stiffness = LANDING), label = "end")
    val hand = remember { TileInMotion() }
    val scope = rememberCoroutineScope()
    val swap = stringResource(SpiralStrings.a11y_native_call_swap_video)

    fun land(velocity: Offset) {
        val moved = hand.at - hand.placeIn(corner, isRightToLeft)
        val next = nearestCorner(corner, moved + velocity * THROW_SECONDS, hand.stage, hand.tile, isRightToLeft)
        // From where the finger left it to its new place
        hand.offset = hand.at - hand.placeIn(next, isRightToLeft)
        state.corner = next
        hand.landing = scope.launch {
            animate(Offset.VectorConverter, hand.offset, Offset.Zero, animationSpec = spring(stiffness = LANDING)) { value, _ ->
                hand.offset = value
            }
        }
    }

    Layout(
        content = {
            Box(
                Modifier
                    .then(
                        if (onSwap == null) {
                            Modifier.clearAndSetSemantics {}
                        } else {
                            Modifier.semantics(mergeDescendants = true) { contentDescription = description }
                        }
                    )
                    .pointerInput(hand, state) {
                        val speed = VelocityTracker()
                        detectDragGestures(
                            onDragStart = {
                                hand.landing?.cancel()
                                speed.resetTracking()
                            },
                            onDragEnd = { speed.calculateVelocity().let { land(Offset(it.x, it.y)) } },
                            // The system took the gesture, for Back at the edge: the tile goes home
                            onDragCancel = { land(Offset.Zero) },
                        ) { change, by ->
                            speed.addPointerInputChange(change)
                            change.consume()
                            hand.offset += by
                        }
                    }
                    .clickable(
                        enabled = onSwap != null,
                        onClickLabel = swap,
                        role = Role.Button,
                        interactionSource = null,
                        indication = null,
                        onClick = { onSwap?.invoke() },
                    ),
                propagateMinConstraints = true,
            ) { content() }
        },
        modifier = modifier.fillMaxSize(),
    ) { measurables, constraints ->
        // A low window has less than the tile is high
        val width = size.width.roundToPx().coerceAtMost((constraints.maxWidth - 2 * margin.width.roundToPx()).coerceAtLeast(0))
        val height = size.height.roundToPx().coerceAtMost((constraints.maxHeight - 2 * margin.height.roundToPx()).coerceAtLeast(0))
        val placeable = measurables.first().measure(Constraints.fixed(width, height))
        layout(constraints.maxWidth, constraints.maxHeight) {
            hand.stage = IntSize(constraints.maxWidth, constraints.maxHeight)
            hand.tile = IntSize(width, height)
            hand.side = side.roundToPx()
            hand.end = end.roundToPx()
            val lowest = (constraints.maxHeight - height - foot).coerceAtLeast(0)
            val wanted = hand.placeIn(corner, isRightToLeft) + hand.offset
            hand.at = Offset(
                x = wanted.x.coerceIn(0f, (constraints.maxWidth - width).toFloat()),
                y = wanted.y.coerceIn(0f, lowest.toFloat()),
            )
            placeable.place(hand.at.round())
        }
    }
}

/** Where the tile is under the finger, and how large the two are; its own for as long as it is shown. */
private class TileInMotion {
    /** From its corner's place. */
    var offset by mutableStateOf(Offset.Zero)
    var landing: Job? = null

    // Written as it is placed, read as it is let go
    var at = Offset.Zero
    var stage = IntSize.Zero
    var tile = IntSize.Zero
    var side = 0
    var end = 0

    fun placeIn(corner: TileCorner, isRightToLeft: Boolean) = Offset(
        x = (if (corner.isEnd != isRightToLeft) stage.width - tile.width - side else side).toFloat(),
        y = (if (corner.isBottom) stage.height - tile.height - end else end).toFloat(),
    )
}

/**
 * The corner nearest to where a drag of [movedBy] from [corner] was headed. It is measured on the screen, while the end is on the right from
 * left to right and on the left from right to left.
 */
internal fun nearestCorner(corner: TileCorner, movedBy: Offset, stage: IntSize, tile: IntSize, isRightToLeft: Boolean): TileCorner {
    val startX = if (corner.isEnd != isRightToLeft) stage.width - tile.width else 0
    val startY = if (corner.isBottom) stage.height - tile.height else 0
    val isOnRight = startX + movedBy.x + tile.width / 2f > stage.width / 2f
    val isBottom = startY + movedBy.y + tile.height / 2f > stage.height / 2f
    return TileCorner.entries.first { it.isEnd == (isOnRight != isRightToLeft) && it.isBottom == isBottom }
}

/** iOS's `spring(duration: 0.3)`. */
private const val LANDING = 439f

/** The small picture: what the 1:1 call has had in its corner. */
private val TILE = DpSize(96.dp, 136.dp)

/** What the tile takes of a side of the 1:1 stage, its margin and a gap beside it included. */
internal val TILE_SIDE = 116.dp

/** How far a throw carries the tile: what it would go in this time. */
private const val THROW_SECONDS = 0.2f
