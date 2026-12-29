/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.appnav.spiral

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.spiral.LocalSpiralLaunchCurtain
import io.element.android.libraries.designsystem.spiral.SpiralLaunchCurtain
import io.element.android.libraries.designsystem.spiral.SpiralLaunchCurtainHost
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The root's splash under a signed-out session's page (the v26.12.3 sync draws that page over it): a bare canvas, so neither TalkBack
 * nor the long wait's spinner says «Loading» under a page that is final, and the page alone keeps the cold start's logo. Any other
 * start shows the logo and its «Loading» as before.
 */
@Config(qualifiers = "h1024dp")
class SpiralSplashTest : RobolectricTest() {
    @Test
    fun `under a signed out session's page the splash is a bare canvas that says nothing and keeps no logo`() =
        runAndroidComposeUiTest<ComponentActivity> {
            setSplash(listOf(aSessionData(isTokenValid = false)))
            onAllNodes(hasContentDescription(activity!!.getString(CommonStrings.common_loading))).assertCountEquals(0)
            onAllNodesWithTag(LOGO_TILE).assertCountEquals(0)
        }

    @Test
    fun `a valid session, or none read yet, shows the logo and its «Loading» as before`() {
        for (sessions in listOf(listOf(aSessionData(isTokenValid = true)), emptyList())) {
            runAndroidComposeUiTest<ComponentActivity> {
                setSplash(sessions)
                onAllNodes(hasContentDescription(activity!!.getString(CommonStrings.common_loading))).assertCountEquals(1)
                onAllNodesWithTag(LOGO_TILE).assertCountEquals(1)
            }
        }
    }

    @Test
    fun `the cold start's logo is kept by the splash, but not under a signed out session's page`() {
        for ((isTokenValid, isKept) in listOf(true to true, false to false)) {
            runAndroidComposeUiTest<ComponentActivity> {
                mainClock.autoAdvance = false
                var curtain: SpiralLaunchCurtain? = null
                setContent {
                    ElementPreview {
                        SpiralLaunchCurtainHost(isLaunch = true) {
                            curtain = LocalSpiralLaunchCurtain.current
                            SpiralSplash(sessionStore = InMemorySessionStore(listOf(aSessionData(isTokenValid = isTokenValid))))
                        }
                    }
                }
                mainClock.advanceTimeBy(LONGER_THAN_THE_HAND_OFF)
                waitForIdle()
                assertWithMessage("the logo kept, a valid session: $isTokenValid").that(curtain!!.isOnScreen).isEqualTo(isKept)
            }
        }
    }

    private fun androidx.compose.ui.test.AndroidComposeUiTest<ComponentActivity>.setSplash(sessions: List<SessionData>) {
        setContent {
            ElementPreview {
                SpiralSplash(sessionStore = InMemorySessionStore(sessions))
            }
        }
    }

    private companion object {
        const val LOGO_TILE = "spiral_logo_tile"
        const val LONGER_THAN_THE_HAND_OFF = 2_000L
    }
}
