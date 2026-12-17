/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.home.impl.spiral.chats

import androidx.activity.ComponentActivity
import androidx.activity.FullyDrawnReporter
import androidx.activity.FullyDrawnReporterOwner
import androidx.activity.compose.LocalFullyDrawnReporterOwner
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.home.impl.roomlist.aRoomListState
import io.element.android.features.home.impl.roomlist.aRoomsContentState
import io.element.android.features.home.impl.roomlist.anEmptyContentState
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.spiral.LocalSpiralLaunchCurtain
import io.element.android.libraries.designsystem.spiral.SpiralLaunchCurtain
import io.element.android.libraries.designsystem.spiral.SpiralLaunchCurtainHost
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/**
 * A cold start is fully drawn (TTFD, `reportFullyDrawn`) once the chats show their rows or their emptiness, and only once
 * (cold-start-research.md § 5 row 6).
 */
class ChatsFullyDrawnTest : RobolectricTest() {
    private var reports = 0

    // The activity's own reporter reports on its window's next draw, which the test doesn't make: this one reports at once
    private val owner = object : FullyDrawnReporterOwner {
        override val fullyDrawnReporter = FullyDrawnReporter({ it.run() }) { reports++ }
    }

    @Test
    fun `not while nothing or the placeholders show, then once when the list is there`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = mutableStateOf(aChatsState(content = ChatsContentState.WaitingForCache))
        setContent {
            CompositionLocalProvider(LocalFullyDrawnReporterOwner provides owner) {
                ElementPreview {
                    ChatsContent(state = state.value, navigation = aNavigation(), lazyListState = rememberLazyListState(), contentPadding = PaddingValues())
                }
            }
        }
        waitForIdle()
        assertWithMessage("waiting for the cache").that(reports).isEqualTo(0)
        state.value = aChatsState(content = ChatsContentState.Placeholders(10))
        waitForIdle()
        assertWithMessage("placeholders").that(reports).isEqualTo(0)
        state.value = aChatsState(aRoomListState(contentState = anEmptyContentState()))
        waitForIdle()
        assertWithMessage("the list").that(reports).isEqualTo(1)
        state.value = aChatsState(content = ChatsContentState.Placeholders(10))
        waitForIdle()
        state.value = aChatsState(aRoomListState(contentState = anEmptyContentState()))
        waitForIdle()
        assertWithMessage("once").that(reports).isEqualTo(1)
    }

    @Test
    fun `rows whose assistant's invite is still read are not drawn yet, for the report nor for the launch's logo`() =
        runAndroidComposeUiTest<ComponentActivity> {
            mainClock.autoAdvance = false
            val state = mutableStateOf(aChatsState(aRoomListState(contentState = aRoomsContentState()), isAwaitingAssistantInvite = true))
            var curtain: SpiralLaunchCurtain? = null
            setContent {
                CompositionLocalProvider(LocalFullyDrawnReporterOwner provides owner) {
                    ElementPreview {
                        SpiralLaunchCurtainHost(isLaunch = true) {
                            curtain = LocalSpiralLaunchCurtain.current
                            ChatsContent(
                                state = state.value,
                                navigation = aNavigation(),
                                lazyListState = rememberLazyListState(),
                                contentPadding = PaddingValues(),
                            )
                        }
                    }
                }
            }
            mainClock.advanceTimeBy(LONGER_THAN_THE_HAND_OFF)
            waitForIdle()
            assertWithMessage("rows awaiting the card").that(reports).isEqualTo(0)
            assertWithMessage("the logo over rows awaiting the card").that(curtain!!.isOnScreen).isTrue()
            state.value = aChatsState(aRoomListState(contentState = aRoomsContentState()))
            mainClock.advanceTimeBy(LONGER_THAN_THE_HAND_OFF)
            waitForIdle()
            assertWithMessage("rows with their card").that(reports).isEqualTo(1)
            assertWithMessage("the logo over rows with their card").that(curtain!!.isOnScreen).isFalse()
        }

    @Test
    fun `chats that leave before they show anything report nothing, as a notification's room pushed over them`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val isHomeShown = mutableStateOf(true)
            setContent {
                CompositionLocalProvider(LocalFullyDrawnReporterOwner provides owner) {
                    ElementPreview {
                        if (isHomeShown.value) {
                            ChatsContent(
                                state = aChatsState(content = ChatsContentState.WaitingForCache),
                                navigation = aNavigation(),
                                lazyListState = rememberLazyListState(),
                                contentPadding = PaddingValues(),
                            )
                        }
                    }
                }
            }
            waitForIdle()
            isHomeShown.value = false
            waitForIdle()
            assertWithMessage("the chats left unshown").that(reports).isEqualTo(0)
        }

    private companion object {
        /** The steady frames' cap and the hand-off, and more. */
        const val LONGER_THAN_THE_HAND_OFF = 2_000L
    }
}
