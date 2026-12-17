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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.spiralColors
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.messageFromMeBackground
import io.element.android.libraries.designsystem.theme.messageFromOtherBackground

/** At most this wide; a card leaves room at its end, as an incoming bubble does (iOS `ChatCardRow`). */
private val CARD_MAX_WIDTH = 340.dp
private val CARD_END_ROOM = 48.dp
private val DISC = 38.dp
private const val DISC_MAX_SCALE = 1.5f

/**
 * A card on the incoming side (W3 § 10.3): a disc with a glyph, a title, its body, the time at the bottom end. Not a message: no
 * menu, reply or reactions, so its only action is [onClick], where the card has one.
 */
@Composable
internal fun SpiralCard(
    icon: ImageVector,
    iconDescription: String?,
    title: String,
    time: String,
    isCritical: Boolean,
    onClick: (() -> Unit)?,
    onClickLabel: String?,
    modifier: Modifier = Modifier,
    isOutgoing: Boolean = false,
    discFill: Color? = null,
    senderName: String? = null,
    avatar: (@Composable () -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    // A call of mine sits on my side, as my messages do (W3 § 9)
    val (start, end) = if (isOutgoing) 16.dp + CARD_END_ROOM to 16.dp else 16.dp to 16.dp + CARD_END_ROOM
    Box(
        contentAlignment = if (isOutgoing) Alignment.TopEnd else Alignment.TopStart,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = start, end = end, top = 5.dp, bottom = 5.dp),
    ) {
        // An incoming call in a group shows who rang beside it, on its bottom edge (W3 § 9)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        avatar?.invoke()
        Column(
            modifier = Modifier
                .widthIn(max = CARD_MAX_WIDTH)
                .clip(RoundedCornerShape(SpiralRadius.callBubble))
                .background(if (isOutgoing) ElementTheme.colors.messageFromMeBackground else ElementTheme.colors.messageFromOtherBackground)
                .then(
                    if (onClick != null) {
                        Modifier.clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
                    } else {
                        Modifier
                    }
                )
                .semantics(mergeDescendants = true) {}
                .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SpiralDisc(icon = icon, description = iconDescription, isCritical = isCritical, fill = discFill)
                Column(modifier = Modifier.weight(1f, fill = false)) {
                    senderName?.let {
                        Text(text = it, style = ElementTheme.typography.fontBodySmMedium, color = ElementTheme.colors.textSecondary, maxLines = 1)
                    }
                    Text(
                        text = title,
                        style = spiralCardTitleStyle(),
                        // Red only on light: the disc says it in the dark
                        color = if (isCritical && ElementTheme.isLightTheme) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textPrimary,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp), content = body)
                }
            }
            Text(
                text = time,
                style = ElementTheme.typography.fontBodyXsRegular,
                color = ElementTheme.colors.textSecondary,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .align(Alignment.End)
                    .padding(top = 2.dp),
            )
        }
        }
    }
}

/** The card's disc: 38 dp, growing with the text to at most 57; blue, or red for a failure. */
@Composable
internal fun SpiralDisc(icon: ImageVector, description: String?, isCritical: Boolean, fill: Color? = null) {
    val scale = LocalDensity.current.fontScale.coerceIn(1f, DISC_MAX_SCALE)
    val side = DISC * scale
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(side)
            .clip(CircleShape)
            .background(fill ?: if (isCritical) ElementTheme.colors.bgCriticalPrimary else ElementTheme.spiralColors.ownBubble),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = Color.White, // raw: the glyph is white on any disc, as on iOS
            modifier = Modifier.size(side * 0.5f),
        )
    }
}

/** Paragraphs of a card's text, 6 dp apart: the model's own blank lines split it too. */
@Composable
internal fun SpiralCardParagraphs(text: String, modifier: Modifier = Modifier) {
    val paragraphs = text.split(BLANK_LINE).map(String::trim).filter(String::isNotEmpty)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        paragraphs.forEach { SpiralCardText(it) }
    }
}

@Composable
internal fun SpiralCardText(text: String, color: Color = ElementTheme.colors.textPrimary) {
    Text(text = text, style = ElementTheme.typography.fontBodySmRegular, color = color)
}

private val BLANK_LINE = Regex("""\n\s*\n""")

/** A card's title: 15.5 sp semibold, as iOS's, between two of the type scale's sizes. */
@Composable
internal fun spiralCardTitleStyle(): TextStyle =
    ElementTheme.typography.fontBodyLgMedium.copy(fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold) // raw: iOS card title, 15.5 pt
