/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.spiralpost.api.LocalSpiralPostListPlace
import io.element.android.features.spiralpost.api.SpiralPostListPlace
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt

/** The room's chat background tells the rows of its list where the list shows, which a post's field measures the keyboard's room against. */
class SpiralChatBackgroundTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a row under the chat background reads where the background shows in the window, the composer below it left out`() {
        var place: SpiralPostListPlace? = null
        var shown = 0 to 0
        rule.setContent {
            ElementTheme {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth().height(56.dp))
                    SpiralChatBackground(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .onGloballyPositioned { shown = it.boundsInWindow().let { b -> b.top.roundToInt() to b.bottom.roundToInt() } },
                        isPictureDrawn = false,
                    ) {
                        place = LocalSpiralPostListPlace.current
                    }
                    // The composer, under the list
                    Box(Modifier.fillMaxWidth().height(80.dp))
                }
            }
        }
        rule.waitForIdle()
        val list = checkNotNull(place)
        assertThat(list.isKnown).isTrue()
        assertThat(list.top to list.bottom).isEqualTo(shown)
        assertThat(list.top).isGreaterThan(0)
        assertThat(list.bottom).isLessThan(rule.activity.window.decorView.height)
    }
}
