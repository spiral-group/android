/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.roomdetails.impl.spiral

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomdetails.impl.aRoomDetailsState
import io.element.android.tests.testutils.giveLeftDisplayCutout
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/**
 * Room details' rows scroll in an area that ends above the navigation bar, as the agent page's (TalkBack walk, 2026-12-05).
 *
 * Compose reports no scroll to TalkBack for the first scroll it is asked for when nothing on the page has changed since TalkBack
 * started reading it. With the rows running on behind the navigation bar, the last row TalkBack reached counted as on screen
 * though the bar hid half of it, so the first scroll was that unreported one, and TalkBack, taking it as failed, jumped back to
 * Back and read the top rows again. Ending the area at the bar makes TalkBack bring that row into view first, a scroll Compose
 * does report, and the scroll after it is then reported too.
 */
class SpiralRoomDetailsScrollAreaTest : RobolectricTest() {
    @Test
    fun `the rows' scroll area ends above the navigation bar`() = runAndroidComposeUiTest<ComponentActivity> {
        showDetails()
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

    // A guard (hardening 6b): in landscape on a phone with a camera hole, the page's back button and rows keep clear of it because
    // Material's default insets of a Scaffold and a top bar include the display cutout. A change of those defaults goes red here
    @Test
    fun `in landscape the page keeps clear of the camera hole on its side`() = runAndroidComposeUiTest<ComponentActivity> {
        showDetails()
        val cutout = (40 * density.density).toInt()
        giveLeftDisplayCutout(cutout)
        assertThat(onNodeWithContentDescription("Back").fetchSemanticsNode().boundsInRoot.left).isAtLeast(cutout.toFloat())
        assertThat(onNode(hasScrollAction()).fetchSemanticsNode().boundsInRoot.left).isAtLeast(cutout.toFloat())
    }

    private fun AndroidComposeUiTest<ComponentActivity>.showDetails() = setContent {
        SpiralRoomDetailsView(
            state = aSpiralRoomDetailsState(aRoomDetailsState()),
            goBack = {},
            onActionClick = {},
            onShareRoom = null,
            openRoomMemberList = {},
            openRoomNotificationSettings = {},
            invitePeople = {},
            openAvatarPreview = { _, _ -> },
            openPollHistory = {},
            openMediaGallery = {},
            openAdminSettings = {},
            onJoinCallClick = {},
            onPinnedMessagesClick = {},
            onThreadsClick = {},
            onSecurityAndPrivacyClick = {},
            onProfileClick = {},
            onReportRoomClick = {},
            onOwnAgentClick = { _, _ -> },
            onAgentsClick = {},
            leaveRoomView = {},
        )
    }
}
