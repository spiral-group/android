/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.core.view.WindowCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.Theme
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantStageState
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsUiState
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** The clock, the battery and Android's buttons are read on every call: a call with a picture is dark in the light theme too. */
@OptIn(ExperimentalTestApi::class)
class CallSystemBarsTest : RobolectricTest() {
    private var state by mutableStateOf(call())
    private var theme by mutableStateOf(Theme.Light)

    @Test
    fun `the bars are light on a call with a picture and dark on one without, in the light theme`() = screen {
        assertThat(areIconsDark()).containsExactly(true, true)
        show(call(theirs = PICTURE))
        assertThat(areIconsDark()).containsExactly(false, false)
        show(call())
        assertThat(areIconsDark()).containsExactly(true, true)
        show(call(own = PICTURE))
        assertThat(areIconsDark()).containsExactly(false, false)
    }

    @Test
    fun `the assistant's page is dark with our camera alone`() = screen {
        val page = AssistantsUiState.NONE.copy(stage = AssistantStageState.unknown(hasButton = true))
        show(call().copy(assistants = page))
        assertThat(areIconsDark()).containsExactly(true, true)
        show(call(own = PICTURE).copy(assistants = page))
        assertThat(areIconsDark()).containsExactly(false, false)
    }

    @Test
    fun `a theme changed during the call leaves the bars to the call`() = screen {
        show(call(theirs = PICTURE))
        for (next in listOf(Theme.Dark, Theme.Light)) {
            runOnUiThread { theme = next }
            waitForIdle()
            assertThat(areIconsDark()).containsExactly(false, false)
        }
        runOnUiThread { theme = Theme.Dark }
        show(call())
        assertThat(areIconsDark()).containsExactly(false, false)
        runOnUiThread { theme = Theme.Light }
        waitForIdle()
        assertThat(areIconsDark()).containsExactly(true, true)
    }

    // Back to a video call through its row (the staging walk, 2026-12-24): the page opens on a call that is dark already, and the app's
    // chosen theme is read a moment later
    @Test
    fun `a page opened on a call with a picture keeps its bars when the chosen theme is read`() {
        theme = Theme.System
        state = call(theirs = PICTURE)
        screen {
            assertThat(areIconsDark()).containsExactly(false, false)
            runOnUiThread { theme = Theme.Light }
            waitForIdle()
            assertThat(areIconsDark()).containsExactly(false, false)
        }
    }

    private fun screen(test: AndroidComposeUiTest<ComponentActivity>.() -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            ElementTheme(theme = theme) {
                CallScreenView(state = state, onMinimise = {}, onOpenSettings = {}, elapsedRealtime = { 0 }) { _, _, _ -> }
            }
        }
        waitForIdle()
        test()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.show(next: CallScreenState) {
        runOnUiThread { state = next }
        waitForIdle()
    }

    /** Of the status bar, then of the navigation bar. */
    private fun AndroidComposeUiTest<ComponentActivity>.areIconsDark(): List<Boolean> {
        val window = checkNotNull(activity).window
        return WindowCompat.getInsetsController(window, window.decorView).run { listOf(isAppearanceLightStatusBars, isAppearanceLightNavigationBars) }
    }

    private fun call(theirs: VideoSource? = null, own: VideoSource? = null) =
        aCallScreenState(CallStatus.Present(people = 2, agents = 0), remoteVideo = theirs, localVideo = own)

    private companion object {
        val PICTURE = VideoSource("@mira:spiral.md:PIXEL", "TR_picture", isLocal = false)
    }
}
