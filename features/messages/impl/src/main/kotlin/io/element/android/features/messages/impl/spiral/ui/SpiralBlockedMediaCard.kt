/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.BubbleInk
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.ProvideBubbleInk
import io.element.android.compound.theme.criticalMarkOnDisc
import io.element.android.compound.theme.spiralColors
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.matrix.ui.R as MatrixUiR

/** The width the card's disc and gap take before its text, for the time beside the text's last line. */
internal val BLOCKED_CARD_LEADING: Dp = 38.dp + 10.dp

/**
 * Media the content scanner refused, as a card in its sender's bubble (W3 § 6.1; iOS `ContentScanningFailureView`, `ChatCardRow`):
 * a disc with the error glyph, the title and why. On the own blue the disc is white with the solid red in it ([criticalMarkOnDisc]) and
 * the text white, as red on blue reads 1.2:1; elsewhere the disc is red with a white glyph, and the title red in light (dark's red is under 4.5:1 on the card).
 */
@Composable
internal fun SpiralBlockedMediaCard(
    isNotFound: Boolean,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    // On the own blue: the critical mark, red on a white disc
    val mark = criticalMarkOnDisc()
    val isOnBlue = mark != null
    val colors = ElementTheme.colors
    val title = if (isNotFound) stringResource(MatrixUiR.string.content_scanner_not_found_title) else stringResource(CommonStrings.content_scanner_unsafe_title)
    val message = if (isNotFound) stringResource(MatrixUiR.string.content_scanner_not_found) else stringResource(CommonStrings.content_scanner_unsafe_message)
    Row(
        modifier = modifier
            .padding(contentPadding)
            .clearAndSetSemantics { contentDescription = "$title. $message" },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .background(mark?.disc ?: colors.bgCriticalPrimary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = CompoundIcons.Error(),
                contentDescription = null,
                tint = mark?.tint ?: colors.iconOnSolidPrimary,
                modifier = Modifier.size(19.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = ElementTheme.typography.fontBodyMdMedium.copy(fontWeight = FontWeight.SemiBold),
                color = when {
                    isOnBlue -> colors.textPrimary
                    ElementTheme.isLightTheme -> colors.textCriticalPrimary
                    else -> colors.textPrimary
                },
            )
            Text(
                text = message,
                style = ElementTheme.typography.fontBodySmRegular,
                color = colors.textSecondary,
                onTextLayout = { onTextLayout?.invoke(it) },
            )
        }
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralBlockedMediaCardPreview() = ElementPreview {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SpiralBlockedMediaCard(isNotFound = false)
        SpiralBlockedMediaCard(isNotFound = true)
        // On an own bubble
        Box(modifier = Modifier.background(ElementTheme.spiralColors.ownBubble, RoundedCornerShape(SpiralRadius.bubble))) {
            ProvideBubbleInk(BubbleInk.Solid) {
                SpiralBlockedMediaCard(isNotFound = false, contentPadding = PaddingValues(12.dp))
            }
        }
    }
}
