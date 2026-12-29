/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect

/**
 * Tells the cold start's curtain that the screen it hands off to shows something, once [isReady]: any such page, such as the chats'
 * rows or placeholders, the closed app's page or a signed-out session's page. Until then the screen keeps the curtain as a logo screen
 * does, so it doesn't leave over the first frames' nothing.
 */
@Composable
fun SpiralLaunchContentReady(isReady: Boolean) {
    val curtain = LocalSpiralLaunchCurtain.current ?: return
    DisposableEffect(curtain, isReady) {
        if (!isReady) curtain.holders++
        onDispose { if (!isReady) curtain.holders-- }
    }
    if (isReady) {
        SideEffect { curtain.isContentReady = true }
    }
}
