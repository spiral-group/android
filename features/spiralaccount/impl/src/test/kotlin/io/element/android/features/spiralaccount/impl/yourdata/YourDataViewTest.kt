/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.yourdata

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant

@OptIn(ExperimentalTestApi::class)
class YourDataViewTest : RobolectricTest() {
    // RELEASE-1.0.5: a Persian date and length are in Persian digits, and a «·» beside «۱» reads as one; the language's separator (iOS's
    // string), as iOS's `callDescription`
    @Test
    @Config(qualifiers = "fa")
    fun `a call's date and its length or Ongoing are joined by the language's separator`() = runAndroidComposeUiTest<ComponentActivity> {
        val start = Instant.parse("2026-10-09T14:23:00Z")
        val rows = persistentListOf(CallRow("1", "Olena", start, start.plusSeconds(25 * 60), start), CallRow("2", "Taras", start, null, start))
        setContent {
            YourDataView(state = aYourDataState(calls = CallsState.Loaded(rows, nextCursor = null, isLoadingMore = false)), onBackClick = {})
        }
        val ongoing = activity!!.getString(SpiralStrings.screen_your_data_call_ongoing)
        onNodeWithText("\u060C $ongoing", substring = true, useUnmergedTree = true).assertExists()
        val length = formatDuration(Duration.ofMinutes(25), activity!!.resources.configuration.locales[0])
        onNodeWithText("\u060C $length", substring = true, useUnmergedTree = true).assertExists()
    }
}
