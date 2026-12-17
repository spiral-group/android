/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.criticalMarkOnDisc
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.timeline.TimelineEvent
import io.element.android.features.messages.impl.timeline.components.isCritical
import io.element.android.features.messages.impl.timeline.components.toIcon
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.isEdited
import io.element.android.features.messages.impl.timeline.model.event.isRedacted
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * Inside the bubble, at its end, on every message (W3 § 6.2; iOS `TimelineItemSendInfoLabel`): the pin, the edited mark and the time, the
 * authenticity mark, the ticks of an own message. It draws in the bubble's ink. A failed send has none of the marks: its red disc is beside
 * the bubble.
 *
 * Tapping it explains the authenticity mark.
 */
@Composable
internal fun SpiralSendInfo(
    event: TimelineItem.Event,
    isPinned: Boolean,
    eventSink: (TimelineEvent.TimelineItemEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    ReportComposition(RowPart.SendInfo, event.eventId?.value ?: event.id.value)
    val progress = LocalSpiralReadProgress.current
    // Recomposes only when this message's ticks change, not with every receipt
    val status by remember(event, progress) { derivedStateOf { event.deliveryStatus(progress.value) } }
    val shield = event.messageShield?.takeUnless { event.failedToSend || event.content.isRedacted() }
    val color = ElementTheme.colors.textSecondary
    // A tap explains the mark (W3 § 6.2); Seen by is in the message's menu (§ 4)
    val action: (() -> Unit)? = shield?.let { { eventSink(TimelineEvent.ShowShieldDialog(it)) } }
    Row(
        modifier = modifier
            .then(
                if (action != null) {
                    Modifier.clickable(onClickLabel = stringResource(CommonStrings.a11y_view_details), role = Role.Button, onClick = action)
                } else {
                    Modifier
                }
            ),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val scale = LocalDensity.current.fontScale
        if (isPinned) {
            Icon(
                imageVector = CompoundIcons.PinSolid(),
                contentDescription = stringResource(CommonStrings.common_pinned),
                tint = color,
                modifier = Modifier.size((PIN * scale).dp),
            )
        }
        val time = if (event.content.isEdited()) "${stringResource(CommonStrings.common_edited_suffix)} ${event.sentTime}" else event.sentTime
        Text(text = time, style = ElementTheme.typography.fontBodyXsRegular, color = color, maxLines = 1)
        if (shield != null) {
            val isCritical = shield.isCritical
            // Red on the blue reads 1.2:1: a critical mark on an own bubble sits on a white disc, in the solid red
            val mark = if (isCritical) criticalMarkOnDisc() else null
            Icon(
                imageVector = shield.toIcon(),
                contentDescription = stringResource(CommonStrings.a11y_encryption_details),
                tint = mark?.tint ?: if (isCritical) ElementTheme.colors.iconCriticalPrimary else color,
                modifier = Modifier
                    .size((SHIELD * scale).dp)
                    .then(if (mark != null) Modifier.background(mark.disc, CircleShape) else Modifier),
            )
        }
        status?.let { SpiralDeliveryTicks(it) }
    }
}

/**
 * A failed send's red disc beside the bubble: 22 dp in a 48 dp target, which opens retry and discard (W3 § 6.2; iOS
 * `TimelineItemSendFailureMark`).
 */
@Composable
internal fun SpiralSendFailureMark(
    event: TimelineItem.Event,
    eventSink: (TimelineEvent.TimelineItemEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(CommonStrings.common_sending_failed)
    Box(
        modifier = modifier
            .size(48.dp)
            .clickable(onClickLabel = stringResource(CommonStrings.a11y_view_details)) { eventSink(TimelineEvent.ShowSendFailureDialog(event)) }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = CompoundIcons.ErrorSolid(),
            contentDescription = null,
            tint = ElementTheme.colors.iconCriticalPrimary,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** "Sending failed" under the bubble, where the time used to be; a chip on the picture. Tapping it offers the retry too. */
@Composable
internal fun SpiralSendFailureLabel(
    event: TimelineItem.Event,
    eventSink: (TimelineEvent.TimelineItemEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .sizeIn(minHeight = 48.dp)
            .clickable { eventSink(TimelineEvent.ShowSendFailureDialog(event)) }
            // The mark beside the bubble says it to TalkBack, once
            .clearAndSetSemantics { hideFromAccessibility() }
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        Text(
            text = stringResource(CommonStrings.common_sending_failed),
            style = ElementTheme.typography.fontBodyXsRegular,
            color = ElementTheme.colors.textCriticalPrimary,
            modifier = Modifier.chatBackgroundChip(),
        )
    }
}

private const val PIN = 12
private const val SHIELD = 16
