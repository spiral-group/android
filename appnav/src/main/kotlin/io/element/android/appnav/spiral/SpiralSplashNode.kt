/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.spiral.SpiralLogoScreen
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * What the root shows while it reads whether anyone is signed in: the logo, as the system splash and the activity's first frame draw it,
 * so a cold start shows one picture until its first screen (cold-start-research.md § 4). Element's empty node drew the canvas there.
 */
class SpiralSplashNode(
    buildContext: BuildContext,
    private val sessionStore: SessionStore,
) : Node(buildContext) {
    @Composable
    override fun View(modifier: Modifier) {
        SpiralSplash(sessionStore = sessionStore, modifier = modifier)
    }
}

/**
 * Since the v26.12.3 sync a signed-out session's page is drawn over this splash, which stays the root. Under it the splash is the bare
 * canvas: no «Loading» for TalkBack and no spinner under a page that is final, and it doesn't keep the cold start's logo, which that
 * page lets go once it knows which page it is. Any other wait shows the logo as before.
 */
@Composable
internal fun SpiralSplash(
    sessionStore: SessionStore,
    modifier: Modifier = Modifier,
) {
    val hasSignedOutSession by remember(sessionStore) {
        sessionStore.sessionsFlow().map { sessions -> sessions.any { !it.isTokenValid } }.distinctUntilChanged()
    }.collectAsState(initial = false)
    if (hasSignedOutSession) {
        Box(modifier.fillMaxSize().background(ElementTheme.colors.bgCanvasDefault))
    } else {
        SpiralLogoScreen(modifier = modifier)
    }
}
