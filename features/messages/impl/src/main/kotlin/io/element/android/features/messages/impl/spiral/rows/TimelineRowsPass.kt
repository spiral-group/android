/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.rows

import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemGroupPosition
import io.element.android.features.messages.impl.timeline.model.event.SpiralContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralGeneratingContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralWelcomeContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEncryptedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemLegacyCallInviteContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRedactedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRtcNotificationContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemStateContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemUnknownContent
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemDaySeparatorModel
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.spiral.timeline.BubbleGroups
import io.element.android.libraries.spiral.timeline.GeneratingMarkers
import io.element.android.libraries.spiral.timeline.GroupPosition
import io.element.android.libraries.spiral.timeline.GroupRow

/**
 * What a build knows besides the rows.
 *
 * @property isDm whether the room is a DM, as the SDK says.
 * @property hiddenInDm the room's create event and my own joins, which a DM doesn't show (W3 § 2.1).
 * @property notTranslated the event ids of the messages with the «Not translated» line (skipped-translation-marker.md § 5).
 * @property isLive whether the rows are the live timeline's: only there does the assistant's welcome await its owner (W3 § 10.5).
 */
data class RowsBuild(val isDm: Boolean, val hiddenInDm: Set<UniqueId>, val notTranslated: Set<String> = emptySet(), val isLive: Boolean = false)

/** Which pass a timeline's rows go through. */
enum class TimelineRowsKind {
    /** The room, a thread, a detached timeline. */
    Messages,

    /** The pinned list: every row alone. */
    Pinned,
}

/**
 * The steps of W3 § 2.2 that work on built rows. Rows are newest first, as upstream's. Runs under the items factory's lock, so it keeps
 * its decorations without a lock of its own.
 */
class TimelineRowsPass(private val kind: TimelineRowsKind) {
    private val decorated = DecoratedRows()
    private val notTranslatedLines = NotTranslatedLines()
    private val welcomes = AwaitingWelcomes()

    /** Where the row stood in the last pass, so that a rebuilt row starts there and isn't copied again when it stays. */
    fun lastPosition(id: UniqueId): TimelineItemGroupPosition = decorated.positionOf(id) ?: TimelineItemGroupPosition.None

    /**
     * Before upstream's grouper, so that a hidden row doesn't count in a fold: in a DM, the create row and my own joins. Then a day
     * separator with no row under it goes, the messages an agent's translation skipped get their line, and the assistant's welcome learns
     * whether the person has written.
     */
    fun visible(rows: List<TimelineItem>, build: RowsBuild): List<TimelineItem> {
        if (kind == TimelineRowsKind.Pinned) return rows
        val shown = if (!build.isDm || build.hiddenInDm.isEmpty()) rows else rows.filterNot { it is TimelineItem.Event && it.id in build.hiddenInDm }
        val days = shown.withoutEmptyDays { it is TimelineItem.Virtual && it.model is TimelineItemDaySeparatorModel }
        val marked = notTranslatedLines.mark(days, build.notTranslated)
        return welcomes.stamp(marked, isLive = build.isLive)
    }

    /**
     * After the grouper: the obsolete generating markers go, then [seen] places "New", then the bubbles' groups, which the marker
     * splits (W3 § 2.2).
     */
    suspend fun process(rows: List<TimelineItem>, seen: suspend (List<TimelineItem>) -> List<TimelineItem> = { it }): List<TimelineItem> {
        if (kind == TimelineRowsKind.Pinned) return rows
        val shown = seen(rows.withoutObsoleteMarkers())
        return decorated.withPositions(shown, BubbleGroups.positions(shown.asReversed().map { it.groupRow() }).asReversed())
    }

    /** A generating marker that a later message bubble of its sender has followed (W3 § 2.2(4)). */
    private fun List<TimelineItem>.withoutObsoleteMarkers(): List<TimelineItem> {
        if (none { it is TimelineItem.Event && it.content is SpiralGeneratingContent }) return this
        val obsolete = GeneratingMarkers.obsolete(
            asReversed().mapNotNull { row ->
                (row as? TimelineItem.Event)?.let {
                    GeneratingMarkers.Row(it.id.value, it.senderId.value, isMessage = it.isBubble(), isGenerating = it.content is SpiralGeneratingContent)
                }
            }
        )
        return if (obsolete.isEmpty()) this else filterNot { it is TimelineItem.Event && it.id.value in obsolete }
    }
}

/** A row as W3 § 5 groups it. */
private fun TimelineItem.groupRow(): GroupRow = when (this) {
    is TimelineItem.Event -> GroupRow(
        id = id.value,
        senderId = senderId.value,
        timestamp = sentTimeMillis,
        hasReactions = reactionsState.reactions.isNotEmpty(),
        kind = if (isBubble()) GroupRow.Kind.Bubble else GroupRow.Kind.Other,
    )
    is TimelineItem.GroupedEvents -> GroupRow(id.value, senderId = "", timestamp = 0, hasReactions = false, kind = GroupRow.Kind.Other)
    is TimelineItem.Virtual -> GroupRow(id.value, senderId = "", timestamp = 0, hasReactions = false, kind = GroupRow.Kind.Other)
}

/** A message bubble: not a state row, a notice card, a call tile, a tools row or the generating marker. */
internal fun TimelineItem.Event.isBubble(): Boolean = when (val content = content) {
    is SpiralContent -> content.isMessage
    is TimelineItemStateContent,
    is TimelineItemLegacyCallInviteContent,
    is TimelineItemRtcNotificationContent -> false
    else -> true
}

/**
 * The assistant's personal welcome, stamped with whether it awaits its owner: the live timeline holds no message of the person's, as iOS
 * reads its message items (`TimelineViewModel+SpiralWelcome.swift`). A state row, a call tile, a notice card, a tools row, a removed or an
 * undecryptable message, or one that failed to parse, isn't writing. A row is
 * copied once and kept while its source row and its stamp stay the same, so that a pass doesn't redraw it.
 */
private class AwaitingWelcomes {
    private val stamped = HashMap<UniqueId, Pair<TimelineItem.Event, TimelineItem.Event>>()

    fun stamp(rows: List<TimelineItem>, isLive: Boolean): List<TimelineItem> {
        if (rows.none { it.isPersonalWelcome() }) {
            stamped.clear()
            return rows
        }
        val awaitsOwner = isLive && rows.none { it is TimelineItem.Event && it.isMine && it.isOwnMessage() }
        val present = HashSet<UniqueId>()
        val result = rows.map { row ->
            if (row !is TimelineItem.Event || !row.isPersonalWelcome()) return@map row
            val content = row.content as SpiralWelcomeContent
            if (content.awaitsOwner == awaitsOwner) return@map row
            present.add(row.id)
            val cached = stamped[row.id]
            if (cached != null && cached.first === row && (cached.second.content as SpiralWelcomeContent).awaitsOwner == awaitsOwner) {
                cached.second
            } else {
                row.copy(content = content.copy(awaitsOwner = awaitsOwner)).also { stamped[row.id] = row to it }
            }
        }
        if (stamped.size > present.size) stamped.keys.retainAll(present)
        return result
    }

    private fun TimelineItem.Event.isOwnMessage() =
        isBubble() && content !is TimelineItemRedactedContent && content !is TimelineItemEncryptedContent && content !is TimelineItemUnknownContent

    private fun TimelineItem.isPersonalWelcome() = this is TimelineItem.Event && (content as? SpiralWelcomeContent)?.isPersonalAssistant == true
}

/**
 * The rows with their group positions, copied only when a position differs; the same source row and position give back the same
 * decorated row, so that an arrival copies at most the rows whose position it changed (A15 § 3.4). A copy of a row calls the SDK for its
 * shield, and a new instance recomposes it.
 */
private class DecoratedRows {
    private val rows = HashMap<UniqueId, Pair<TimelineItem.Event, TimelineItem.Event>>()

    fun positionOf(id: UniqueId): TimelineItemGroupPosition? = rows[id]?.second?.groupPosition

    fun withPositions(shown: List<TimelineItem>, positions: List<GroupPosition>): List<TimelineItem> {
        val result = ArrayList<TimelineItem>(shown.size)
        val seen = HashSet<UniqueId>(shown.size)
        shown.forEachIndexed { index, row ->
            if (row !is TimelineItem.Event) {
                result.add(row)
                return@forEachIndexed
            }
            seen.add(row.id)
            val position = positions[index].toUpstream()
            val cached = rows[row.id]
            val decorated = when {
                cached != null && cached.first === row && cached.second.groupPosition == position -> cached.second
                row.groupPosition == position -> row
                else -> row.copy(groupPosition = position)
            }
            rows[row.id] = row to decorated
            result.add(decorated)
        }
        if (rows.size > seen.size) rows.keys.retainAll(seen)
        return result
    }

    private fun GroupPosition.toUpstream() = when (this) {
        GroupPosition.Single -> TimelineItemGroupPosition.None
        GroupPosition.First -> TimelineItemGroupPosition.First
        GroupPosition.Middle -> TimelineItemGroupPosition.Middle
        GroupPosition.Last -> TimelineItemGroupPosition.Last
    }
}
