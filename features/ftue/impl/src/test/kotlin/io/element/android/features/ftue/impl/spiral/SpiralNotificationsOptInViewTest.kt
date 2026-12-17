/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.ftue.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.ftue.impl.notifications.NotificationsOptInEvent
import io.element.android.features.ftue.impl.notifications.NotificationsOptInState
import io.element.android.libraries.permissions.api.aPermissionsState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.assertNodeWithTextIsDisplayed
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

class SpiralNotificationsOptInViewTest : RobolectricTest() {
    @Test
    fun `Allow asks the system and Not now goes on, through upstream's events`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<NotificationsOptInEvent>()
        setContent { SpiralNotificationsOptInView(state = aState(events)) }
        assertNodeWithTextIsDisplayed(SpiralStrings.screen_notification_optin_spiral_title)
        onNodeWithTag(TestTags.spiralNotificationsAllow.value).performScrollTo().performClick()
        onNodeWithTag(TestTags.spiralNotificationsNotNow.value).performScrollTo().performClick()
        events.assertList(listOf(NotificationsOptInEvent.ContinueClicked, NotificationsOptInEvent.NotNowClicked))
    }

    @Test
    fun `Back does nothing, the person answers`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<NotificationsOptInEvent>(expectEvents = false)
        setContent { SpiralNotificationsOptInView(state = aState(events)) }
        activity!!.onBackPressedDispatcher.onBackPressed()
        waitForIdle()
        assertThat(activity!!.isFinishing).isFalse()
        assertNodeWithTextIsDisplayed(SpiralStrings.screen_notification_optin_spiral_title)
    }

    private fun aState(events: EventsRecorder<NotificationsOptInEvent>) = NotificationsOptInState(
        notificationsPermissionState = aPermissionsState(showDialog = false),
        eventSink = events,
    )
}
