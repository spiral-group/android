/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.appnav.spiral

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.designsystem.spiral.SPIRAL_LAUNCH_CURTAIN_TAG
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** The activity's content around the migrations: the logo while it is only asked whether one is to run, and on a launch the curtain. */
class SpiralMigrationGateTest : RobolectricTest() {
    @Test
    fun `asking draws the logo, a running migration its screen, and then the app`() = runAndroidComposeUiTest<ComponentActivity> {
        val action = mutableStateOf<AsyncData<Unit>>(AsyncData.Uninitialized)
        setContent {
            SpiralMigrationGate(
                migrationAction = action.value,
                migration = { Text("migration") },
                app = { Text("app") },
                isLaunch = false,
            )
        }
        onNodeWithContentDescription(activity!!.getString(CommonStrings.common_loading)).assertExists()
        onNodeWithTag(SPIRAL_LAUNCH_CURTAIN_TAG).assertDoesNotExist()
        onNodeWithText("migration").assertDoesNotExist()
        action.value = AsyncData.Loading(Unit)
        waitForIdle()
        onNodeWithContentDescription(activity!!.getString(CommonStrings.common_loading)).assertDoesNotExist()
        onNodeWithText("migration").assertExists()
        action.value = AsyncData.Success(Unit)
        waitForIdle()
        onNodeWithText("migration").assertDoesNotExist()
        onNodeWithText("app").assertExists()
    }

    @Test
    fun `a launch has the curtain over the logo, which stays while only the logo is beneath`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setContent {
            SpiralMigrationGate(
                migrationAction = AsyncData.Uninitialized,
                migration = { Text("migration") },
                app = { Text("app") },
                isLaunch = true,
            )
        }
        mainClock.advanceTimeBy(2_000)
        onNodeWithTag(SPIRAL_LAUNCH_CURTAIN_TAG).assertExists()
    }

    @Test
    fun `a migration at a launch (a fresh install, an update) is the logo's wait, and the curtain leaves only for the app`() =
        runAndroidComposeUiTest<ComponentActivity> {
            mainClock.autoAdvance = false
            val action = mutableStateOf<AsyncData<Unit>>(AsyncData.Uninitialized)
            setContent {
                SpiralMigrationGate(
                    migrationAction = action.value,
                    migration = { Text("migration") },
                    app = { Text("app") },
                    isLaunch = true,
                )
            }
            mainClock.advanceTimeByFrame()
            action.value = AsyncData.Loading(Unit)
            Snapshot.sendApplyNotifications()
            mainClock.advanceTimeBy(2_000)
            // Not its spinner, which would end the curtain over itself
            onNodeWithText("migration").assertDoesNotExist()
            onNodeWithTag(SPIRAL_LAUNCH_CURTAIN_TAG).assertExists()
            action.value = AsyncData.Success(Unit)
            Snapshot.sendApplyNotifications()
            mainClock.advanceTimeBy(1_000)
            onNodeWithTag(SPIRAL_LAUNCH_CURTAIN_TAG).assertDoesNotExist()
            onNodeWithText("app").assertExists()
        }
}
