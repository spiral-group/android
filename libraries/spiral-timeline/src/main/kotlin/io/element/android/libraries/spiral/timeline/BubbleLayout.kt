/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import kotlin.math.min

/**
 * Where a message's bubble stands in its row, in dp (W3 § 5, § 6.1; iOS `TimelineItemBubbledStylerView`). The margins and gaps are
 * iOS's (AD39).
 */
object BubbleLayout {
    /** From the screen's edge to the bubble, or to the avatar beside it. */
    const val EDGE = 16

    /** Kept free on the side the bubble doesn't stand on. */
    const val OTHER_SIDE = 48

    /** The widest a bubble grows, on a tablet too; the row's paddings give the rest of its limit. */
    const val MAX_WIDTH = 340

    /** The sender's avatar beside an incoming bubble of a group room, and the gap after it. */
    const val AVATAR = 32
    const val AVATAR_GAP = 8

    /** Above the first bubble of a group, besides the 1 each row keeps above and below it: 2 between two bubbles of a group. */
    const val GROUP_GAP = 8
    const val ROW_GAP = 1

    /** The bubble's corner, and the smaller one at its sender's side, bottom (the board's, AD39); a card's all round (W3 § 6.1). */
    const val CORNER = 18
    const val SENDER_CORNER = 6
    const val CARD_CORNER = 24

    /** A bubble's four corners, by the layout's start and end. */
    data class Corners(val topStart: Int, val topEnd: Int, val bottomEnd: Int, val bottomStart: Int)

    /** The board's bubble has its small corner at its sender's side, bottom; a card (the call summary) none. */
    fun corners(isMine: Boolean, isCard: Boolean): Corners = when {
        isCard -> Corners(CARD_CORNER, CARD_CORNER, CARD_CORNER, CARD_CORNER)
        isMine -> Corners(CORNER, CORNER, SENDER_CORNER, CORNER)
        else -> Corners(CORNER, CORNER, CORNER, SENDER_CORNER)
    }

    /** What the row shows of its sender. */
    data class Sender(
        /** The name, above the first bubble of a group. */
        val showsName: Boolean,
        /** The avatar, beside the last bubble of a group. */
        val showsAvatar: Boolean,
        /** The avatar's column, empty beside the bubbles that don't show it. */
        val hasAvatarColumn: Boolean,
    )

    /** An incoming bubble of a group room shows its sender; a DM and one's own don't. */
    fun sender(position: GroupPosition, isMine: Boolean, isDm: Boolean): Sender {
        if (isMine || isDm) return Sender(showsName = false, showsAvatar = false, hasAvatarColumn = false)
        return Sender(
            showsName = position == GroupPosition.Single || position == GroupPosition.First,
            showsAvatar = position == GroupPosition.Single || position == GroupPosition.Last,
            hasAvatarColumn = true,
        )
    }

    /** The space above a row: one gap above every group, mine or another's. */
    fun topGap(position: GroupPosition): Int = ROW_GAP + if (position == GroupPosition.Single || position == GroupPosition.First) GROUP_GAP else 0
}

/**
 * The height of one picture or video in the timeline (W3 § 8.3; iOS `TimelineMediaFrame`): from its declared size, between 100 and 300,
 * never drawn higher than it is. Its width follows from its ratio and the bubble's, and a picture whose size isn't known is a square of
 * [UNKNOWN_SIDE], so the row has its size before anything loads.
 *
 * The declared height is the file's pixels, compared with dp as they are: iOS compares the same pixels with points
 * (`MediaInfoProxy.size`), so a picture is drawn the same size on both.
 */
object MediaFrame {
    const val MIN_HEIGHT = 100
    const val MAX_HEIGHT = 300

    /** The side of a square drawn for a picture whose size isn't known. */
    const val UNKNOWN_SIDE = 100

    /** The ratio to draw a picture with, and the most it may be drawn high. */
    data class Frame(val aspectRatio: Float, val maxHeight: Int)

    /** Its ratio within [maxHeight], or a square of [UNKNOWN_SIDE] when its ratio isn't known. */
    fun of(aspectRatio: Float?, declaredHeight: Int?): Frame = if (aspectRatio != null && aspectRatio > 0f && aspectRatio.isFinite()) {
        Frame(aspectRatio, maxHeight(declaredHeight))
    } else {
        Frame(1f, UNKNOWN_SIDE)
    }

    /** The most it may be drawn high. A picture under 100 high is drawn 100 high; one without a height up to 300. */
    fun maxHeight(declaredHeight: Int?): Int = when {
        declaredHeight == null || declaredHeight <= 0 -> MAX_HEIGHT
        declaredHeight < MIN_HEIGHT -> MIN_HEIGHT
        else -> min(MAX_HEIGHT, declaredHeight)
    }
}
