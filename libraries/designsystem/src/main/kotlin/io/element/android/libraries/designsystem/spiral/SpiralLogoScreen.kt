/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.spiral.generated.SpiralAvatarSize
import io.element.android.libraries.designsystem.R
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.utils.DelayedVisibility
import io.element.android.libraries.ui.strings.CommonStrings
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** The tile's side, wherever a screen of the logo draws it. */
internal val spiralLogoTileSize = SpiralAvatarSize.large

/** iOS's launch image, which the system splash draws too: the tile in the middle of 152 of its 96, room for its shadow. */
internal val spiralLaunchLogoSize = spiralLogoTileSize * (152f / 96f)

/** The test tag of a drawn tile, the logo screen's or the curtain's. */
internal const val SPIRAL_LOGO_TILE_TAG = "spiral_logo_tile"

private val indicatorOffset = spiralLogoTileSize / 2 + 48.dp
private val indicatorDelay = 3.seconds

/**
 * The wait between two screens, such as after the sign-in page and while the session is restored: Spiral's tile alone, always at
 * the same place, so that two owners that draw it can take turns unseen. A wait longer than 3 s shows that it goes on.
 *
 * Under the cold start's curtain ([SpiralLaunchCurtain]) it draws the canvas only, for as long as the curtain is on screen: the curtain
 * draws the tile and makes it leave, and a second tile fading out beneath it would show through. Once the curtain
 * is gone, a logo screen still there draws its own (a wait that goes on after the hand-off).
 */
@Composable
fun SpiralLogoScreen(
    modifier: Modifier = Modifier,
) {
    val label = stringResource(CommonStrings.common_loading)
    val curtain = LocalSpiralLaunchCurtain.current
    val isUnderCurtain = curtain?.isOnScreen == true
    DisposableEffect(curtain) {
        curtain?.let { it.holders++ }
        onDispose { curtain?.let { it.holders-- } }
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ElementTheme.colors.bgCanvasDefault)
            // Nothing beneath the curtain is there for TalkBack: it hides the screen while it is up
            .semantics { if (!isUnderCurtain) contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (!isUnderCurtain) {
            SpiralEdgedLogo()
            SpiralLogoWaitIndicator()
        }
    }
}

/**
 * The tile with its edge (decision 370: on white the white figure melted into the page): a hairline and a soft shadow in light, the
 * line alone in dark, baked into the image as iOS bakes them into its launch image, so the system splash, the cold start's first
 * frame and a wait draw the same picture. [spiralLaunchLogoSize] square, with the tile of [spiralLogoTileSize] in its middle. Light or
 * dark by the app's theme, as the canvas it is drawn on, not by the configuration: below API 31 an in-app theme isn't the system's.
 */
@Composable
internal fun SpiralEdgedLogo(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(if (ElementTheme.isLightTheme) R.drawable.spiral_launch_logo_light else R.drawable.spiral_launch_logo_dark),
        contentDescription = null,
        modifier = modifier
            .size(spiralLaunchLogoSize)
            .testTag(SPIRAL_LOGO_TILE_TAG),
    )
}

/** The long wait's indicator below the centred tile, shared by every owner of the logo. Placed in a box centred on the tile. */
@Composable
internal fun SpiralLogoWaitIndicator() {
    // Placed from the centre, so that it does not move the tile when it appears; the screen's «Loading» says it
    Box(modifier = Modifier.offset(y = indicatorOffset).clearAndSetSemantics {}) {
        DelayedVisibility(duration = rememberRestOfTheWait()) {
            CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                color = ElementTheme.colors.iconTertiary,
                strokeWidth = 2.dp,
            )
        }
    }
}

/** The owners that take turns wait for the same thing: the indicator of one goes on in the next. */
@Composable
private fun rememberRestOfTheWait(): Duration {
    val rest = remember { timeToTheWaitMark() }
    DisposableEffect(Unit) {
        logoWait.enter()
        onDispose { logoWait.leave() }
    }
    return rest
}

/** How long until the wait mark, when the indicator shows: 3 s from when the logo was first drawn. */
internal fun timeToTheWaitMark(): Duration = indicatorDelay - logoWait.elapsed()

private val logoWait = LogoWait(TimeSource.Monotonic)

@PreviewsDayNight
@Composable
internal fun SpiralLogoScreenPreview() = ElementPreview {
    SpiralLogoScreen()
}
