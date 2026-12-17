/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.feed.api.model.FeedNotificationSettings
import io.element.android.libraries.feed.api.model.FeedPushAudience
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Rule
import org.junit.Test

class FeedNotificationSettingsViewTest : RobolectricTest() {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val events = mutableListOf<FeedNotificationSettingsEvent>()

    private fun aState(content: FeedNotificationSettingsContent, isSaveFailed: Boolean = false) =
        FeedNotificationSettingsState(content = content, saving = null, isSaveFailed = isSaveFailed, eventSink = { events += it })

    @Test
    fun `a failed read says so with Retry`() = with(rule) {
        setContent { FeedNotificationSettingsView(state = aState(FeedNotificationSettingsContent.Failed)) }
        onNodeWithText(activity.getString(SpiralStrings.screen_feed_notification_settings_load_failed)).assertExists()
        onNodeWithText(activity.getString(CommonStrings.action_retry)).performClick()
        assertThat(events).containsExactly(FeedNotificationSettingsEvent.Retry)
        Unit
    }

    @Test
    fun `the feed being off is no section at all`() = with(rule) {
        setContent { FeedNotificationSettingsView(state = aState(FeedNotificationSettingsContent.Unavailable)) }
        assertThat(onAllNodes(hasText(activity.getString(SpiralStrings.screen_feed_notification_settings_title))).fetchSemanticsNodes()).isEmpty()
        Unit
    }

    @Test
    fun `a failed save is a dialog, dismissed by its button, and a row offers its two values`() = with(rule) {
        val settings = FeedNotificationSettings(FeedPushAudience.Everyone, FeedPushAudience.Everyone, FeedPushAudience.Everyone)
        setContent { FeedNotificationSettingsView(state = aState(FeedNotificationSettingsContent.Loaded(settings), isSaveFailed = true)) }
        onNodeWithText(activity.getString(SpiralStrings.screen_feed_notification_settings_save_failed)).assertExists()
        onNodeWithText(activity.getString(CommonStrings.action_ok)).performClick()
        assertThat(events).containsExactly(FeedNotificationSettingsEvent.DismissSaveFailed)
        events.clear()
        onNodeWithText(activity.getString(SpiralStrings.screen_feed_notification_settings_likes)).performClick()
        onNodeWithText(activity.getString(SpiralStrings.screen_feed_notification_settings_off)).performClick()
        assertThat(events).containsExactly(FeedNotificationSettingsEvent.Set(FeedPushKind.Likes, FeedPushAudience.Off))
        Unit
    }

    // While the rows wait, each has the shape it will have: the row under the section doesn't move when they come

    @Test
    fun `waiting rows have their final size, and so has a row being saved`() = with(rule) {
        var state by mutableStateOf(aState(FeedNotificationSettingsContent.Loading))
        setContent { SectionAndRowBelow(state) }
        val first = onNodeWithTag(ROW_BELOW).getUnclippedBoundsInRoot().top
        for (next in listOf(aState(mixed), aState(loaded), aState(mixed).copy(saving = FeedPushKind.Comments))) {
            state = next
            waitForIdle()
            assertThat(onNodeWithTag(ROW_BELOW).getUnclippedBoundsInRoot().top).isEqualTo(first)
        }
    }

    @Test
    fun `at font scale 2 too, where a value goes under its kind`() = with(rule) {
        var state by mutableStateOf(aState(FeedNotificationSettingsContent.Loading))
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                SectionAndRowBelow(state)
            }
        }
        val first = onNodeWithTag(ROW_BELOW).getUnclippedBoundsInRoot().top
        for (next in listOf(aState(mixed), aState(loaded))) {
            state = next
            waitForIdle()
            assertThat(onNodeWithTag(ROW_BELOW).getUnclippedBoundsInRoot().top).isEqualTo(first)
        }
    }

    @Test
    fun `a value newer than the build is drawn whole, over two lines, and pushes the rest down`() = with(rule) {
        val newer = FeedNotificationSettingsContent.Loaded(
            FeedNotificationSettings(FeedPushAudience.Other("following"), FeedPushAudience.Everyone, FeedPushAudience.Off)
        )
        setContent { SectionAndRowBelow(aState(newer)) }
        val kind = onNodeWithText(activity.getString(SpiralStrings.screen_feed_notification_settings_likes), useUnmergedTree = true).getUnclippedBoundsInRoot()
        val words = onNodeWithText(activity.getString(SpiralStrings.screen_feed_notification_settings_update_required), useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val next = onNodeWithText(activity.getString(SpiralStrings.screen_feed_notification_settings_comments), useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        // Under its kind, and the next row starts below it: nothing drawn over another
        assertThat(words.top).isAtLeast(kind.bottom)
        assertThat(next.top).isAtLeast(words.bottom)
        assertThat(onNodeWithTag(ROW_BELOW).getUnclippedBoundsInRoot().top)
            .isAtLeast(onNodeWithText(activity.getString(SpiralStrings.screen_feed_notification_settings_footer)).getUnclippedBoundsInRoot().bottom)
        Unit
    }

    /** The section as the settings place it, with the next section's row (Sounds) under it. */
    @Composable
    private fun SectionAndRowBelow(state: FeedNotificationSettingsState) {
        Column {
            FeedNotificationSettingsView(state = state)
            Box(Modifier.fillMaxWidth().height(48.dp).testTag(ROW_BELOW))
        }
    }

    private val loaded = FeedNotificationSettingsContent.Loaded(
        FeedNotificationSettings(FeedPushAudience.Everyone, FeedPushAudience.Everyone, FeedPushAudience.Everyone)
    )
    private val mixed = FeedNotificationSettingsContent.Loaded(
        FeedNotificationSettings(FeedPushAudience.Off, FeedPushAudience.Everyone, FeedPushAudience.Off)
    )
}

private const val ROW_BELOW = "row-below"
