/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.utils

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/** How long the reason stays when nothing else clears it: a later touch that goes through does. */
internal val OBSCURED_TOUCH_MESSAGE_DURATION = 5.seconds

/**
 * Why the button under it did nothing, inside the app's own window: a toast is another window over the button (Android 11 draws it in
 * SystemUI), so every retap while it was up was dropped again and queued another. Put it next to the protected buttons. Below Android 12
 * its place, [padding] included, is always held and only its words fade in, so that nothing moves under the finger as it comes, in a
 * dialog or a scrolling page as in a bar. A polite live region, so a screen reader reads it as it comes. It leaves with its screen or
 * dialog, so the next one opens without it. From Android 12 nothing is ever dropped, and it is no node at all.
 */
@Composable
fun ObscuredTouchMessage(
    notice: ObscuredTouchNotice,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(bottom = 12.dp),
) {
    if (!notice.holdsPlace && !notice.isShown) return
    LaunchedEffect(notice.drops) {
        if (notice.isShown) {
            delay(OBSCURED_TOUCH_MESSAGE_DURATION)
            notice.clear()
        }
    }
    DisposableEffect(notice) {
        onDispose { notice.clear() }
    }
    val alpha by animateFloatAsState(targetValue = if (notice.isShown) 1f else 0f, label = "obscured touch message")
    // The live region stays while the words come and go, so that their coming is a change inside it that is read
    Box(modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(padding)
                .graphicsLayer { this.alpha = alpha }
                // Hidden, it holds its place only: nothing to read or find
                .then(if (notice.isShown) Modifier.testTag(TestTags.spiralObscuredTouchMessage) else Modifier.clearAndSetSemantics {}),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = CompoundIcons.InfoSolid(),
                contentDescription = null,
                tint = ElementTheme.colors.iconSecondary,
                modifier = Modifier.padding(top = 2.dp).size(16.dp),
            )
            Text(
                text = stringResource(SpiralStrings.common_touch_obscured_by_app),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
    }
}
