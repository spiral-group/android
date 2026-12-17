/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import androidx.compose.runtime.Composable
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.designsystem.spiral.LocalSpiralLaunchCurtain
import io.element.android.libraries.designsystem.spiral.SpiralLaunchCurtainHost
import io.element.android.libraries.designsystem.spiral.SpiralLogoScreen
import io.element.android.libraries.designsystem.spiral.rememberIsLaunch

/**
 * What the activity draws around the app's migrations: the app once they are done, their screen while one runs, and the logo while it
 * is only asked whether anything is to migrate. On a launch, the cold start's curtain is over all of it from the first frame: the
 * system splash's picture, until the screen it hands off to is there (cold-start-research.md § 4). A migration that runs under the
 * curtain (a fresh install, an update) is a wait of the logo too: its own screen, a spinner, would only end the curtain over itself.
 */
@Composable
fun SpiralMigrationGate(
    migrationAction: AsyncData<Unit>,
    migration: @Composable () -> Unit,
    app: @Composable () -> Unit,
    isLaunch: Boolean = rememberIsLaunch(),
) {
    SpiralLaunchCurtainHost(isLaunch = isLaunch) {
        val isUnderCurtain = LocalSpiralLaunchCurtain.current?.isOnScreen == true
        when {
            migrationAction.isSuccess() -> app()
            migrationAction.isUninitialized() || migrationAction.isLoading() && isUnderCurtain -> SpiralLogoScreen()
            else -> migration()
        }
    }
}
