/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.spiral.rows.isBubble
import io.element.android.features.messages.impl.timeline.model.ReadReceiptData
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiral.timeline.ReadProgressState
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList

/**
 * How far the room's live timeline has been read, for the ticks and Seen by (W3 § 4). Provided only there: in a thread and the other
 * timelines an own message shows the ring, then one tick, never two. Not in the rows: a receipt that moves changes no row.
 *
 * @property state who read how far.
 * @property isShown two ticks and Seen by, off with Share presence.
 * @property seenBy everyone who reached the event, whoever got furthest first.
 */
@Immutable
class SpiralReadProgress(
    val state: ReadProgressState,
    val isShown: Boolean,
    val seenBy: (EventId) -> ImmutableList<ReadReceiptData>,
)

/**
 * The read progress as a state that stays the same object: the rows never read it, only each send info, through a derived state, so a
 * receipt that moves recomposes only the ticks it changes (A15 § 7.4, gate G7).
 */
val LocalSpiralReadProgress = compositionLocalOf<State<SpiralReadProgress?>> { NoReadProgress }

private object NoReadProgress : State<SpiralReadProgress?> {
    override val value: SpiralReadProgress? get() = null
}

/** One tick when the server has it, two when read; Matrix has no "delivered to a device". */
enum class DeliveryStatus { Sending, Sent, Read }

/**
 * An own message bubble's status; none for a failed send, whose mark is beside the bubble, and for anyone else's. Without [progress] (a
 * thread, a focused timeline) a sent message has one tick.
 */
fun TimelineItem.Event.deliveryStatus(progress: SpiralReadProgress?): DeliveryStatus? {
    if (!isMine || !isBubble()) return null
    return when (pendingSend()?.second) {
        is LocalEventSendState.Failed -> null
        is LocalEventSendState.Sending -> DeliveryStatus.Sending
        is LocalEventSendState.Sent, null -> {
            val eventId = eventId ?: return DeliveryStatus.Sending
            if (progress != null && progress.isShown && progress.state.isRead(eventId.value)) DeliveryStatus.Read else DeliveryStatus.Sent
        }
    }
}

/** A message someone reached, anyone's, with Share presence on: the message's menu offers Seen by (W3 § 4; iOS `hasReaders`). */
fun TimelineItem.Event.hasReaders(progress: SpiralReadProgress?): Boolean {
    val eventId = eventId ?: return false
    return progress != null && progress.isShown && progress.state.readersOf(eventId.value).isNotEmpty()
}

/** A ring while sending, one tick, two ticks: drawn, as Compound has no double tick (iOS `TimelineDeliveryStatusView`). */
@Composable
fun SpiralDeliveryTicks(status: DeliveryStatus, modifier: Modifier = Modifier) {
    val label = when (status) {
        DeliveryStatus.Sending -> stringResource(CommonStrings.common_sending)
        DeliveryStatus.Sent -> stringResource(CommonStrings.common_sent)
        DeliveryStatus.Read -> stringResource(SpiralStrings.a11y_message_read)
    }
    // Text sizes scale it, as the time beside it
    val scale = LocalDensity.current.fontScale
    val color = ElementTheme.colors.iconSecondary
    Box(modifier = modifier.semantics { contentDescription = label }, contentAlignment = Alignment.CenterEnd) {
        if (status == DeliveryStatus.Sending) {
            Icon(
                imageVector = CompoundIcons.Circle(),
                contentDescription = null,
                tint = color,
                modifier = Modifier.size((12 * scale).dp),
            )
        } else {
            val count = if (status == DeliveryStatus.Read) 2 else 1
            Canvas(modifier = Modifier.size(width = (SLOT_WIDTH * scale).dp, height = (10 * scale).dp)) {
                val unit = size.height / 10

                // A tick isn't an arrow: it doesn't mirror. Drawn from its right, so that one and two end at the same place.
                fun point(x: Float, y: Float, from: Float = 9.5f) = Offset(size.width - (from - x) * unit, y * unit)
                val path = Path().apply {
                    val start = if (count > 1) point(1.6f, 6.5f) else point(0.5f, 5.2f)
                    moveTo(start.x, start.y)
                    point(3.4f, 8.6f).let { lineTo(it.x, it.y) }
                    point(9.2f, 1.2f).let { lineTo(it.x, it.y) }
                    if (count > 1) {
                        point(0.5f, 5.2f, from = 14.5f).let { moveTo(it.x, it.y) }
                        point(3.4f, 8.6f, from = 14.5f).let { lineTo(it.x, it.y) }
                        point(9.2f, 1.2f, from = 14.5f).let { lineTo(it.x, it.y) }
                    }
                }
                drawPath(path, color = color, style = Stroke(width = (1.3f * scale).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

/** The width of two ticks, kept for one as well. */
private const val SLOT_WIDTH = 15

@PreviewsDayNight
@Composable
internal fun SpiralDeliveryTicksPreview() = ElementPreview {
    Column(modifier = Modifier.padding(8.dp)) {
        DeliveryStatus.entries.forEach { SpiralDeliveryTicks(it, modifier = Modifier.padding(4.dp)) }
    }
}
