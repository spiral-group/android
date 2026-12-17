/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.introduction

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.spiralColors
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.spiralcatalog.impl.ui.CatalogCardMetrics
import io.element.android.features.spiralcatalog.impl.ui.CatalogStill
import io.element.android.features.spiralcatalog.impl.ui.rememberCatalogStill
import io.element.android.libraries.designsystem.spiral.SpiralIcons
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.ImmutableList

/**
 * The first visit's introduction (I7 § 1.2; iOS `InteractivePostCatalogIntroduction`): three real posts fanned out with the Peek looking
 * over the middle one, what posts are, the three things they do, and «See the catalogue» at the bottom. Its stills are P4's three.
 */
@Composable
fun CatalogIntroductionView(
    items: ImmutableList<SpiralCatalogItem>,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 12.dp),
        ) {
            Fan(items, Modifier.padding(top = 4.dp))
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 28.dp),
            ) {
                Text(
                    text = stringResource(SpiralStrings.screen_interactive_catalog_intro_title),
                    style = ElementTheme.typography.fontHeadingXlBold,
                    color = ElementTheme.colors.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(SpiralStrings.screen_interactive_catalog_intro_line),
                    style = ElementTheme.typography.fontBodyLgRegular,
                    color = ElementTheme.colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.padding(top = 28.dp),
            ) {
                Feature(
                    icon = rememberVectorPainter(CompoundIcons.Group()),
                    tint = ElementTheme.colors.iconAccentPrimary,
                    title = stringResource(SpiralStrings.screen_interactive_catalog_intro_together_title),
                    detail = stringResource(SpiralStrings.screen_interactive_catalog_intro_together_detail),
                )
                Feature(
                    icon = rememberVectorPainter(CompoundIcons.VisibilityOff()),
                    tint = ElementTheme.colors.textDecorative4,
                    title = stringResource(SpiralStrings.screen_interactive_catalog_intro_sealed_title),
                    detail = stringResource(SpiralStrings.screen_interactive_catalog_intro_sealed_detail),
                )
                Feature(
                    icon = painterResource(SpiralIcons.peek),
                    tint = ElementTheme.colors.iconSuccessPrimary,
                    title = stringResource(SpiralStrings.screen_interactive_catalog_intro_agent_title),
                    detail = stringResource(SpiralStrings.screen_interactive_catalog_intro_agent_detail),
                )
            }
        }
        Button(
            text = stringResource(SpiralStrings.screen_interactive_catalog_intro_action),
            onClick = onDone,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = CatalogCardMetrics.screenMargin)
                .padding(bottom = 12.dp),
        )
    }
}

/** One of the three things a post does: its glyph on a tinted tile of the chat's surface, its title and its line, read as one. */
@Composable
private fun Feature(icon: Painter, tint: Color, title: String, detail: String) {
    val tile = RoundedCornerShape(SpiralRadius.block)
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = "$title, $detail" },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(44.dp)
                .background(ElementTheme.spiralColors.chatBackgroundSurface, tile)
                .background(tint.copy(alpha = 0.14f), tile),
        ) {
            Icon(painter = icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
            Text(text = title, style = ElementTheme.typography.fontBodyLgMedium, color = ElementTheme.colors.textPrimary)
            Text(text = detail, style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textSecondary)
        }
    }
}

/** Three posts: one upright in the middle, two behind it tilted ±12°, the Peek's head over the middle one. Drawn at size before stills come. */
@Composable
private fun Fan(items: ImmutableList<SpiralCatalogItem>, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .height(SIDE + 40.dp)
            .clearAndSetSemantics {},
    ) {
        FanCard(items.getOrNull(0), SIDE_BEHIND, Modifier.offset(x = (-88).dp, y = 14.dp).rotate(-12f))
        FanCard(items.getOrNull(2), SIDE_BEHIND, Modifier.offset(x = 88.dp, y = 14.dp).rotate(12f))
        Box(contentAlignment = Alignment.TopCenter) {
            Icon(
                painter = painterResource(SpiralIcons.peek),
                contentDescription = null,
                tint = ElementTheme.colors.iconAccentPrimary,
                modifier = Modifier
                    .size(40.dp)
                    .offset(y = (-30).dp),
            )
            FanCard(items.getOrNull(1), SIDE)
        }
    }
}

@Composable
private fun FanCard(item: SpiralCatalogItem?, side: Dp, modifier: Modifier = Modifier) {
    val still = item?.let { rememberCatalogStill(it) }
    val shape = RoundedCornerShape(SpiralRadius.bubble)
    CatalogStill(
        still = still,
        modifier = modifier
            .size(side)
            .shadow(elevation = 3.dp, shape = shape)
            .clip(shape),
    )
}

private val SIDE = 150.dp
private val SIDE_BEHIND = 132.dp
