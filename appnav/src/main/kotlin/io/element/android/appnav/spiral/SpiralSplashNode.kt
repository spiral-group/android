/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import io.element.android.libraries.designsystem.spiral.SpiralLogoScreen

/**
 * What the root shows while it reads whether anyone is signed in: the logo, as the system splash and the activity's first frame draw it,
 * so a cold start shows one picture until its first screen (cold-start-research.md § 4). Element's empty node drew the canvas there.
 */
class SpiralSplashNode(buildContext: BuildContext) : Node(buildContext) {
    @Composable
    override fun View(modifier: Modifier) {
        SpiralLogoScreen(modifier = modifier)
    }
}
