/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.surface

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Rule
import org.junit.Test

/** A post's cover (W9 § 8.9, I6 § 2.5): its label is read while it shows, and not once the app shows and speaks for itself. */
class SpiralPostCoverLayerTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a cover's label is read while it shows, and not once the app shows`() {
        var isShown by mutableStateOf(true)
        rule.setContent {
            SpiralPostCoverLayer(isShown = isShown, alpha = { if (isShown) 1f else 0f }) {
                Box(Modifier.semantics { contentDescription = "Interactive post: Poll, version 2" })
            }
        }
        rule.onNodeWithContentDescription("Interactive post: Poll, version 2").assertExists()

        isShown = false
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Interactive post: Poll, version 2").assertDoesNotExist()
    }
}
