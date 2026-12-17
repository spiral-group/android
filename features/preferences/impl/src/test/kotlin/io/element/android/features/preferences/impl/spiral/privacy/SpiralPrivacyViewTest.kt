/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.preferences.impl.spiral.privacy

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.features.preferences.impl.R
import io.element.android.features.preferences.impl.moderation.ModerationAndSafetyEvent
import io.element.android.features.preferences.impl.moderation.aModerationAndSafetyState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EnsureNeverCalled
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

class SpiralPrivacyViewTest : RobolectricTest() {
    @Test
    fun `the AI row comes first and a tap switches it`() = runAndroidComposeUiTest {
        val events = EventsRecorder<AiConsentRowEvent>()
        setView(AiConsentRow.Known(granted = false), events)

        val ai = onNodeWithTag(TestTags.spiralPrivacyAiConsent.value).fetchSemanticsNode().boundsInRoot.top
        val presence = onNodeWithText(text(R.string.screen_advanced_settings_share_presence)).fetchSemanticsNode().boundsInRoot.top
        assertThat(ai).isLessThan(presence)
        onNodeWithTag(TestTags.spiralPrivacyAiConsent.value).performClick()

        events.assertSingle(AiConsentRowEvent.Set(granted = true))
    }

    @Test
    fun `a remembered value is drawn and takes no tap`() = runAndroidComposeUiTest {
        setView(AiConsentRow.Remembered(granted = true), EventsRecorder(expectEvents = false))

        onNodeWithText(text(SpiralStrings.screen_advanced_settings_ai_consent_title)).assertExists()
        onNodeWithTag(TestTags.spiralPrivacyAiConsent.value).performClick()
    }

    @Test
    fun `a failed read keeps the row, says so, and Retry reads again`() = runAndroidComposeUiTest {
        val events = EventsRecorder<AiConsentRowEvent>()
        setView(AiConsentRow.Failed, events)

        onNodeWithText(text(CommonStrings.common_something_went_wrong_message)).assertExists()
        onNodeWithText(text(CommonStrings.action_retry)).performClick()

        events.assertSingle(AiConsentRowEvent.Retry)
    }

    @Test
    fun `no platform - no AI row`() = runAndroidComposeUiTest {
        setView(AiConsentRow.NoPlatform, EventsRecorder(expectEvents = false))

        onNodeWithText(text(SpiralStrings.screen_advanced_settings_ai_consent_title)).assertDoesNotExist()
    }

    @Test
    fun `presence says it is the account's privacy too, and switches as upstream's`() = runAndroidComposeUiTest {
        val moderation = EventsRecorder<ModerationAndSafetyEvent>()
        setView(AiConsentRow.Known(granted = true), EventsRecorder(expectEvents = false), moderation)

        onNodeWithText(text(SpiralStrings.screen_advanced_settings_share_presence_account_description)).assertExists()
        onNodeWithText(text(R.string.screen_advanced_settings_share_presence)).performClick()

        moderation.assertSingle(ModerationAndSafetyEvent.SetSharePresenceEnabled(true))
    }

    // TalkBack walk, 2026-12-06: at 200 % the page scrolls, and with its rows running on behind the navigation bar TalkBack's first
    // scroll was one Compose doesn't report, so TalkBack went back to Back and the title (as room details did, 2026-12-05)
    @Test
    fun `the rows' scroll area ends above the navigation bar`() = runAndroidComposeUiTest {
        setView(AiConsentRow.Known(granted = false), EventsRecorder(expectEvents = false))
        val navigationBar = 48 * density.density
        runOnUiThread {
            val composeView = activity!!.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navigationBar.toInt()))
                .build()
            ViewCompat.dispatchApplyWindowInsets(composeView, insets)
        }
        waitForIdle()
        val page = onRoot().fetchSemanticsNode().boundsInRoot
        val rows = onNode(hasScrollAction()).fetchSemanticsNode().boundsInRoot
        assertThat(rows.bottom).isWithin(1f).of(page.bottom - navigationBar.toInt())
    }

    // In landscape a camera's cutout at the side: the rows stay clear of it, as upstream's PreferencePage keeps them
    @Test
    fun `the rows keep clear of a cutout at the side`() = runAndroidComposeUiTest {
        setView(AiConsentRow.Known(granted = false), EventsRecorder(expectEvents = false))
        val cutout = 40 * density.density
        runOnUiThread {
            val composeView = activity!!.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(cutout.toInt(), 0, 0, 0))
                .build()
            ViewCompat.dispatchApplyWindowInsets(composeView, insets)
        }
        waitForIdle()
        val ai = onNodeWithTag(TestTags.spiralPrivacyAiConsent.value).fetchSemanticsNode().boundsInRoot
        assertThat(ai.left).isAtLeast(cutout.toInt() - 1f)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.text(res: Int) = activity!!.getString(res)

    private fun AndroidComposeUiTest<ComponentActivity>.setView(
        row: AiConsentRow,
        events: EventsRecorder<AiConsentRowEvent>,
        moderation: EventsRecorder<ModerationAndSafetyEvent> = EventsRecorder(expectEvents = false),
    ) {
        setContent {
            SpiralPrivacyView(
                state = aModerationAndSafetyState(eventSink = moderation),
                aiConsent = AiConsentRowState(row = row, eventSink = events),
                onBackClick = EnsureNeverCalled(),
                onOpenBlockedUsers = EnsureNeverCalled(),
            )
        }
    }
}
