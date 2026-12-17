/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.spiralColors
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.spiral.strings.SpiralStrings

/** At this font scale and above a name takes four lines, as iOS's accessibility sizes do (I7 § 1.6). */
internal const val LARGE_FONT_SCALE = 1.5f

/**
 * A template's card (I7 § 1.3; iOS `InteractivePostCatalogTemplateCell`): one block shaped like an incoming message, the still on top with
 * a «New» badge when the catalogue names it new, then its name and one line. Every card is as tall as two lines of each (four of the name
 * at large sizes), so a shelf never changes height as it scrolls.
 */
@Composable
fun CatalogTemplateCell(
    item: SpiralCatalogItem,
    side: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val still = rememberCatalogStill(item)
    val label = if (item.isNew) stringResource(SpiralStrings.a11y_interactive_catalog_new, item.title) else item.title
    val titleLines = if (LocalDensity.current.fontScale >= LARGE_FONT_SCALE) 4 else 2
    val shape = RoundedCornerShape(SpiralRadius.bubble)
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .width(side)
            .shadow(elevation = 2.dp, shape = shape)
            .background(ElementTheme.spiralColors.chatBackgroundSurface, shape)
            .clip(shape)
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                // The name, then its line, read as one: iOS reads the line as the card's hint
                contentDescription = "$label, ${item.description}"
                role = Role.Button
                onClick {
                    onClick()
                    true
                }
            }
            .padding(CatalogCardMetrics.stillInset)
            .padding(bottom = 4.dp),
    ) {
        Box {
            CatalogStill(still, Modifier.size(side - CatalogCardMetrics.stillInset * 2).clip(RoundedCornerShape(CatalogCardMetrics.stillRadius)))
            if (item.isNew) CatalogNewBadge(Modifier.padding(6.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(
                text = item.title,
                style = ElementTheme.typography.fontBodyMdMedium,
                color = ElementTheme.colors.textPrimary,
                maxLines = titleLines,
                minLines = titleLines,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.description,
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** «New» on a card's still: a quiet label on the chat's surface. */
@Composable
private fun CatalogNewBadge(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(SpiralStrings.screen_interactive_catalog_new_badge),
        style = ElementTheme.typography.fontBodyXsMedium,
        color = ElementTheme.colors.textActionAccent,
        modifier = modifier
            .background(ElementTheme.spiralColors.chatBackgroundSurface, CircleShape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}
