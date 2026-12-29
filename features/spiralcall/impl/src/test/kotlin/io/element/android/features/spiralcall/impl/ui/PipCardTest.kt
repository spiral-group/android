/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralcall.core.SeatNote
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.toImmutableList
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/** The small window of a call without a picture (operator, 2026-12-28, look A). */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PipCardTest : RobolectricTest() {
    private var state by mutableStateOf(aCallScreenState(PRESENT))

    @Test
    fun `a call of two shows who and how long, and counts nobody`() = window(aCallScreenState(PRESENT)) {
        onNodeWithText("Mira Testova").assertIsDisplayed()
        onNodeWithText("4:12").assertIsDisplayed()
        onNodeWithText("people", substring = true).assertDoesNotExist()
        onNodeWithContentDescription("Muted").assertDoesNotExist()
    }

    @Test
    fun `their microphone off is marked before the clock`() = window(aCallScreenState(PRESENT, isPeerMuted = true)) {
        onNodeWithContentDescription("Muted").assertIsDisplayed()
        onNodeWithText("4:12").assertIsDisplayed()
    }

    @Test
    fun `a reconnection, a hold and a missing key stand in the clock's place`() = window(aCallScreenState(CallStatus.Reconnecting)) {
        onNodeWithText("Reconnecting…").assertIsDisplayed()
        onNodeWithText("4:12").assertDoesNotExist()
        state = aCallScreenState(CallStatus.OnHold)
        onNodeWithText("On hold").assertIsDisplayed()
        // Theirs, not ours
        state = aCallScreenState(PRESENT, peerNote = SeatNote.ON_HOLD)
        onNodeWithText("On hold").assertIsDisplayed()
        state = aCallScreenState(PRESENT, peerNote = SeatNote.RECONNECTING)
        onNodeWithText("Reconnecting…").assertIsDisplayed()
        state = aCallScreenState(PRESENT, peerNote = SeatNote.WAITING_FOR_KEYS)
        onNodeWithText("Waiting for encryption…").assertIsDisplayed()
        onNodeWithText("4:12").assertDoesNotExist()
    }

    @Test
    fun `a call that is recorded says so, over a group too`() = window(aCallScreenState(PRESENT)) {
        onNodeWithContentDescription("This call is being recorded").assertDoesNotExist()
        state = aCallScreenState(PRESENT, isRecording = true)
        onNodeWithContentDescription("This call is being recorded").assertIsDisplayed()
        state = aCallScreenState(PRESENT, isRecording = true, group = group(TARAS, ME))
        onNodeWithContentDescription("This call is being recorded").assertIsDisplayed()
    }

    @Test
    fun `a group shows whoever has the stage, three of the others and how many more`() =
        window(aCallScreenState(PRESENT, title = "Family", group = group(TARAS, MIRA, OKSANA, LEV, IRYNA, BOHDAN, ME))) {
            onNodeWithText("Taras").assertIsDisplayed()
            onNodeWithText("Family").assertDoesNotExist()
            onNodeWithText("4:12").assertDoesNotExist()
            // Oneself isn't among them
            onNodeWithContentDescription("Mira, Oksana, Lev, Iryna, Bohdan").assertIsDisplayed()
            onNodeWithText("+2", useUnmergedTree = true).assertExists()
        }

    @Test
    fun `another speaker takes the window over, and only their name stays`() = window(aCallScreenState(PRESENT, group = group(TARAS, OKSANA, ME))) {
        onNodeWithText("Taras").assertIsDisplayed()
        state = aCallScreenState(PRESENT, group = group(OKSANA, TARAS, ME))
        waitForIdle()
        onNodeWithText("Oksana").assertIsDisplayed()
        onNodeWithText("Taras").assertDoesNotExist()
    }

    @Test
    fun `with one other person in the group the clock stays, and their own reconnection takes its place`() =
        window(aCallScreenState(PRESENT, group = group(TARAS, ME))) {
            onNodeWithText("4:12").assertIsDisplayed()
            state = aCallScreenState(PRESENT, group = group(TARAS.copy(note = SeatNote.RECONNECTING), MIRA, ME))
            onNodeWithText("Reconnecting…").assertIsDisplayed()
            onNodeWithContentDescription("Mira").assertDoesNotExist()
        }

    @Test
    fun `alone in a group one sees the group, never oneself`() =
        window(aCallScreenState(CallStatus.Waiting(agents = 1), title = "Family", group = group(ME))) {
            onNodeWithText("Family").assertIsDisplayed()
            onNodeWithText("Waiting for others…").assertIsDisplayed()
            onNodeWithText("Olena").assertDoesNotExist()
        }

    @Test
    fun `a camera with no picture yet leaves the card where it is, and a window that opens on a picture shows none at first`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val picture = VideoSource("@mira:spiral.md:PIXEL", "TR_remote", isLocal = false)
            var isOpen by mutableStateOf(true)
            state = aCallScreenState(PRESENT)
            setContent {
                if (isOpen) {
                    CallScreenView(
                        state = state,
                        onMinimise = {},
                        onOpenSettings = {},
                        isInPip = true,
                        elapsedRealtime = { NOW },
                        video = { _, look, _ -> look.meanwhile?.invoke() },
                    )
                }
            }
            mainClock.autoAdvance = false
            state = aCallScreenState(PRESENT, remoteVideo = picture)
            mainClock.advanceTimeBy(100)
            onNodeWithText("4:12").assertIsDisplayed()

            isOpen = false
            mainClock.advanceTimeBy(100)
            isOpen = true
            mainClock.advanceTimeBy(100)
            onNodeWithText("4:12").assertDoesNotExist()
            mainClock.advanceTimeBy(300)
            onNodeWithText("4:12").assertIsDisplayed()
        }

    @Test
    fun `after a picture the next speaker's picture brings no card with it at once`() = runAndroidComposeUiTest<ComponentActivity> {
        val first = VideoSource("@mira:spiral.md:PIXEL", "TR_first", isLocal = false)
        var hasCome by mutableStateOf(false)
        state = aCallScreenState(PRESENT)
        setContent {
            CallScreenView(
                state = state,
                onMinimise = {},
                onOpenSettings = {},
                isInPip = true,
                elapsedRealtime = { NOW },
                video = { _, look, _ -> if (!hasCome) look.meanwhile?.invoke() },
            )
        }
        mainClock.autoAdvance = false
        // A card, then the picture with its first frame
        state = aCallScreenState(PRESENT, remoteVideo = first)
        Snapshot.sendApplyNotifications()
        mainClock.advanceTimeBy(100)
        hasCome = true
        Snapshot.sendApplyNotifications()
        mainClock.advanceTimeBy(100)
        onNodeWithText("4:12").assertDoesNotExist()
        // Another camera, its first frame on the way
        hasCome = false
        state = aCallScreenState(PRESENT, remoteVideo = first.copy(trackId = "TR_second"))
        Snapshot.sendApplyNotifications()
        mainClock.advanceTimeBy(100)
        onNodeWithText("4:12").assertDoesNotExist()
        mainClock.advanceTimeBy(300)
        onNodeWithText("4:12").assertIsDisplayed()
    }

    @Test
    fun `in the smallest window a name over a state is whole on one line, however large the text`() =
        window(aCallScreenState(CallStatus.OnHold, title = "Olena Koval"), width = 108.dp, height = 192.dp, fontScale = 2f) {
            assertThat(lineOf("Olena Koval")).isEqualTo("Olena Koval")
            assertThat(cut("Olena Koval")).isFalse()
        }

    @Test
    fun `large text gives the clock's line to the name, and keeps what the call says of itself`() = window(aCallScreenState(PRESENT), fontScale = 2f) {
        onNodeWithText("Mira Testova").assertIsDisplayed()
        onNodeWithText("4:12").assertDoesNotExist()
        // No room is kept for what isn't there: over the face (88 dp, and 21 to the name) is as much as under the name
        val name = onNodeWithText("Mira Testova").getBoundsInRoot()
        assertThat((name.top - 109.dp).value).isWithin(4f).of(320f - name.bottom.value)
        state = aCallScreenState(CallStatus.OnHold)
        onNodeWithText("On hold").assertIsDisplayed()
        // The name has its two lines over a state and over the others' faces too, but not in the smallest window, where it is whole on one
        assertThat(lineOf("Mira Testova")).isEqualTo("Mira ")
        state = aCallScreenState(PRESENT, group = group(TARAS.copy(avatarName = "Taras Hrytsenko"), MIRA, LEV, ME))
        assertThat(lineOf("Taras Hrytsenko")).isEqualTo("Taras ")
        assertThat(cut("Taras Hrytsenko")).isFalse()
        onNodeWithContentDescription("Mira, Lev").assertIsDisplayed()
    }

    @Test
    fun `whatever stands under the name, the name keeps its place`() = window(aCallScreenState(PRESENT)) {
        val before = onNodeWithText("Mira Testova").getBoundsInRoot()
        for (next in listOf(
            aCallScreenState(CallStatus.Reconnecting),
            aCallScreenState(CallStatus.OnHold),
            aCallScreenState(PRESENT, peerNote = SeatNote.CONNECTING),
            aCallScreenState(PRESENT, group = group(MIRA.copy(avatarName = "Mira Testova"), TARAS, LEV, ME)),
        )) {
            state = next
            assertThat(onNodeWithText("Mira Testova").getBoundsInRoot()).isEqualTo(before)
        }
    }

    @Test
    fun `a name too long for its line is written smaller, and its line stays as high`() = window(aCallScreenState(PRESENT, title = "Mira")) {
        val short = onNodeWithText("Mira").getBoundsInRoot()
        state = aCallScreenState(PRESENT, title = "Oleksandra Koval")
        val long = onNodeWithText("Oleksandra Koval").getBoundsInRoot()
        assertThat((long.right - long.left).value).isAtMost(164f)
        assertThat(long.bottom - long.top).isEqualTo(short.bottom - short.top)
        assertThat(cut("Oleksandra Koval")).isFalse()
        // Cut even so: then it isn't small as well
        state = aCallScreenState(PRESENT, title = "Oleksandra Volodymyrivna Kovalenko")
        assertThat(cut("Oleksandra Volodymyrivna Kovalenko")).isTrue()
        assertThat(sizeOf("Oleksandra Volodymyrivna Kovalenko")).isEqualTo(20.sp)
    }

    @Test
    fun `large text breaks no word`() = window(aCallScreenState(CallStatus.Reconnecting, title = "Oleksandra Koval"), fontScale = 2f) {
        assertThat(lineOf("Reconnecting…")).isEqualTo("Reconnecting…")
        state = aCallScreenState(PRESENT, title = "Oleksandra Volodymyrivna")
        assertThat(lineOf("Oleksandra Volodymyrivna")).isEqualTo("Oleksandra ")
        assertThat(cut("Oleksandra Volodymyrivna")).isFalse()
    }

    @Test
    fun `everything is whole in the smallest window and in one on its side`() = everythingIsWhole(listOf(108 to 192, 192 to 108, 240 to 135, 257 to 108), 1f)

    @Test
    fun `everything is whole in them with large text too`() = everythingIsWhole(listOf(108 to 192, 240 to 135, 257 to 108), 2f)

    /** A group's stage is less tall than a phone. */
    @Test
    fun `everything is whole in the windows between and past them with large text`() = everythingIsWhole(
        listOf(130 to 180, 145 to 200, 160 to 222, 180 to 250, 200 to 278, 210 to 291, 220 to 305, 240 to 333, 180 to 320, 240 to 380, 270 to 375),
        2f,
    )

    /** A column gives its last child only what height is left, so what is too high ends right at the window's edge: some room must stay under it. */
    private fun everythingIsWhole(sizes: List<Pair<Int, Int>>, fontScale: Float) = runAndroidComposeUiTest<ComponentActivity> {
        var size by mutableStateOf(sizes.first())
        show(fontScale) { size }
        for (next in sizes) {
            size = next
            state = aCallScreenState(CallStatus.OnHold)
            val words = onNodeWithText("On hold").getBoundsInRoot()
            assertWithMessage("the words in $next").that(words.bottom.value).isLessThan(next.second - 1f)
            state = aCallScreenState(CallStatus.Waiting(agents = 0), title = "Oleksandra Koval")
            val waiting = onNodeWithText("Waiting for others…").getBoundsInRoot()
            assertWithMessage("who is waited for in $next").that(waiting.bottom.value).isLessThan(next.second - 1f)
            state = aCallScreenState(PRESENT, group = group(TARAS, MIRA, OKSANA, LEV, IRYNA, ME))
            val faces = onNodeWithContentDescription("Mira, Oksana, Lev, Iryna").getBoundsInRoot()
            assertWithMessage("the faces in $next").that(faces.bottom.value).isLessThan(next.second - 1f)
        }
    }

    private fun window(
        first: CallScreenState,
        width: Dp = 180.dp,
        height: Dp = 320.dp,
        fontScale: Float = 1f,
        test: AndroidComposeUiTest<ComponentActivity>.() -> Unit,
    ) = runAndroidComposeUiTest<ComponentActivity> {
        state = first
        show(fontScale) { width.value.toInt() to height.value.toInt() }
        test()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.show(fontScale: Float, size: () -> Pair<Int, Int>) = setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            Box(Modifier.size(size().first.dp, size().second.dp)) {
                CallScreenView(state, onMinimise = {}, onOpenSettings = {}, isInPip = true, elapsedRealtime = { NOW }, video = { _, _, _ -> })
            }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.cut(text: String): Boolean = layout(text).run { isLineEllipsized(lineCount - 1) }

    private fun AndroidComposeUiTest<ComponentActivity>.sizeOf(text: String) = layout(text).layoutInput.style.fontSize

    private fun AndroidComposeUiTest<ComponentActivity>.lineOf(text: String): String = layout(text).run { text.substring(0, getLineEnd(0)) }

    private fun AndroidComposeUiTest<ComponentActivity>.layout(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(text).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single()
    }

    private fun group(stage: SeatState, vararg strip: SeatState) = GroupCallState(stage, strip.toList().toImmutableList(), hasVideo = true)

    private companion object {
        const val NOW = 1_000_000L
        val PRESENT = CallStatus.Present(people = 2, agents = 0)
        val TARAS = seat("taras", "Taras")
        val MIRA = seat("mira", "Mira")
        val OKSANA = seat("oksana", "Oksana")
        val LEV = seat("lev", "Lev")
        val IRYNA = seat("iryna", "Iryna")
        val BOHDAN = seat("bohdan", "Bohdan")
        val ME = seat("me", null)

        fun seat(id: String, name: String?) = SeatState(
            userId = "@$id:spiral.md",
            name = name,
            avatarName = name ?: "Olena",
            avatarUrl = null,
            isLocal = name == null,
            isSpeaking = false,
            isMuted = false,
            note = null,
            video = null,
            isStreamPaused = false,
            heardIn = null,
        )
    }
}
