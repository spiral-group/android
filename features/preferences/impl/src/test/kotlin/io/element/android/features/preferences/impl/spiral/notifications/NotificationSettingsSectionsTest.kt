/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.preferences.impl.spiral.notifications

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.preferences.api.NotificationSettingsSection
import io.element.android.features.preferences.impl.R
import io.element.android.features.preferences.impl.notifications.NotificationSettingsView
import io.element.android.features.preferences.impl.notifications.aNotificationSettingsState
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

/** A16-4: the feed's section has its place in the notification settings (W10 § 8.4), filled by A21. */
class NotificationSettingsSectionsTest : RobolectricTest() {
    @Config(qualifiers = "h3000dp")
    @Test
    fun `a contributed section is drawn at its place`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            NotificationSettingsView(
                state = aNotificationSettingsState(),
                onOpenEditDefault = {},
                onTroubleshootNotificationsClick = {},
                onBackClick = {},
                feedSection = { Text("section ${NotificationSettingsSection.Place.AfterMessages.name}") },
            )
        }
        val feed = onNodeWithText("section ${NotificationSettingsSection.Place.AfterMessages.name}").performScrollTo().fetchSemanticsNode().boundsInRoot
        val sounds = onNodeWithText(activity!!.getString(R.string.screen_notification_settings_sound_section_title)).fetchSemanticsNode().boundsInRoot
        assertThat(feed.top).isLessThan(sounds.top)
    }
}
