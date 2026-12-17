/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.element.android.features.feed.impl.activity.SpiralFeedActivityView
import io.element.android.features.feed.impl.activity.aFeedActivityState
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Rule
import org.junit.Test

/** A message the session posts while a Feed page is on top shows on that page, not later on Home. */
class FeedPageSnackbarsTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a message posted while a Feed page shows is shown there`() = with(rule) {
        val dispatcher = SnackbarDispatcher()
        setContent {
            FeedPageSnackbars(dispatcher) { snackbarHost ->
                SpiralFeedActivityView(state = aFeedActivityState(), onBack = {}, onOpen = {}, fixedNow = PREVIEW_NOW, snackbarHost = snackbarHost)
            }
        }
        dispatcher.post(SnackbarMessage(SpiralStrings.screen_feed_share_failed))
        waitForIdle()
        onNodeWithText(activity.getString(SpiralStrings.screen_feed_share_failed)).assertExists()
        Unit
    }
}
