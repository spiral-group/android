/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.userprofile.shared.spiral

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.userprofile.api.UserProfileEvent
import io.element.android.features.userprofile.api.spiral.SpiralProfileState
import io.element.android.features.userprofile.shared.aUserProfileState
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The profile's actions on Spiral's action row, as room details draw theirs (operator, 2026-11-30): whole words, one title size, never
 * below 14 dp above 100 %, a hyphen only as the last resort, every action a touch target. In Ukrainian, on the narrowest phone.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "uk-w320dp-h1024dp")
class SpiralProfileActionsTest : RobolectricTest() {
    private val dmRoomId = RoomId("!dm:spiral.md")
    private val titles = listOf(CommonStrings.action_message, CommonStrings.action_call, CommonStrings.common_video, CommonStrings.action_share)

    private fun AndroidComposeUiTest<ComponentActivity>.show(
        state: SpiralProfileState = aSpiralProfileState(profile = aUserProfileState(canCall = true, dmRoomId = dmRoomId)),
        fontScale: Float = 1f,
        onShareUser: (() -> Unit)? = {},
        onStartCall: (RoomId, CallIntent) -> Unit = { _, _ -> },
    ) = setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            SpiralUserProfileView(
                state = state,
                onShareUser = onShareUser,
                onOpenDm = {},
                onStartCall = onStartCall,
                goBack = {},
                openAvatarPreview = { _, _ -> },
                onVerifyClick = {},
            )
        }
    }

    @Test
    fun `the Ukrainian actions keep their words whole at 100 percent on 320 dp`() = runAndroidComposeUiTest<ComponentActivity> {
        show()
        val sizes = titles.map { activity!!.getString(it) }.associateWith { title ->
            val layout = layoutOf(title)
            assertWithMessage("\"$title\" breaks inside a word at ${breaksInsideWords(title, layout)}").that(breaksInsideWords(title, layout)).isEmpty()
            layout.layoutInput.style.fontSize.value
        }
        // One size for the row, never smaller than Compound's smallest body
        assertWithMessage("the sizes $sizes").that(sizes.values.toSet()).hasSize(1)
        assertWithMessage("the sizes $sizes").that(sizes.values.min()).isAtLeast(11f)
        assertTouchTargets()
    }

    // «Зателефонувати» is wider than the row can give it at 14 dp: only it may break, with a hyphen, the last resort
    @Test
    fun `at 200 percent on 320 dp no title is under 14 dp and only the widest word breaks, with a hyphen`() = runAndroidComposeUiTest<ComponentActivity> {
        show(fontScale = 2f)
        val call = activity!!.getString(CommonStrings.action_call)
        val sizes = titles.map { activity!!.getString(it) }.associateWith { title ->
            val layout = layoutOf(title)
            val insideWords = breaksInsideWords(title, layout)
            if (title != call) assertWithMessage("\"$title\" breaks inside a word at $insideWords").that(insideWords).isEmpty()
            if (insideWords.isNotEmpty()) {
                assertWithMessage("\"$title\" breaks inside a word without a hyphen").that(layout.layoutInput.style.hyphens).isEqualTo(Hyphens.Auto)
            }
            layout.layoutInput.style.fontSize.value
        }
        // One size for the row, never smaller than the medium body at 100 %
        assertWithMessage("the sizes $sizes").that(sizes.values.toSet()).hasSize(1)
        assertWithMessage("the sizes $sizes").that(sizes.values.min() * 2f).isAtLeast(14f - 0.01f)
        assertTouchTargets()
    }

    @Test
    fun `each action does what it says`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<UserProfileEvent>()
        val calls = mutableListOf<Pair<RoomId, CallIntent>>()
        var shared = 0
        show(
            state = aSpiralProfileState(profile = aUserProfileState(canCall = true, dmRoomId = dmRoomId, eventSink = events)),
            onShareUser = { shared++ },
            onStartCall = { room, intent -> calls += room to intent },
        )
        clickOn(CommonStrings.action_message)
        clickOn(CommonStrings.action_call)
        clickOn(CommonStrings.common_video)
        clickOn(CommonStrings.action_share)
        events.assertSingle(UserProfileEvent.StartDM)
        assertThat(calls).containsExactly(dmRoomId to CallIntent.AUDIO, dmRoomId to CallIntent.VIDEO).inOrder()
        assertThat(shared).isEqualTo(1)
    }

    @Test
    fun `the own profile offers no Message, a person who can't be called no Call or Video, one without a link no Share`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show(state = aSpiralProfileState(profile = aUserProfileState(isCurrentUser = true, canCall = false)), onShareUser = null)
            titles.forEach { onNodeWithText(activity!!.getString(it)).assertDoesNotExist() }
        }

    @Test
    fun `the own profile with a link offers Share alone`() = runAndroidComposeUiTest<ComponentActivity> {
        var shared = 0
        show(state = aSpiralProfileState(profile = aUserProfileState(isCurrentUser = true, canCall = false)), onShareUser = { shared++ })
        clickOn(CommonStrings.action_share)
        assertThat(shared).isEqualTo(1)
        titles.minus(CommonStrings.action_share).forEach { onNodeWithText(activity!!.getString(it)).assertDoesNotExist() }
    }

    @Test
    fun `a person who can't be called is offered Message and Share`() = runAndroidComposeUiTest<ComponentActivity> {
        show(state = aSpiralProfileState(profile = aUserProfileState(canCall = false)))
        onNodeWithText(activity!!.getString(CommonStrings.action_message)).assertExists()
        onNodeWithText(activity!!.getString(CommonStrings.action_share)).assertExists()
        onNodeWithText(activity!!.getString(CommonStrings.action_call)).assertDoesNotExist()
        onNodeWithText(activity!!.getString(CommonStrings.common_video)).assertDoesNotExist()
    }

    private fun breaksInsideWords(title: String, layout: TextLayoutResult): List<Int> {
        val shown = layout.layoutInput.text.text
        return (0 until layout.lineCount - 1).map { layout.getLineEnd(it, visibleEnd = true) }
            .filterNot { shown.getOrNull(it)?.isWhitespace() == true }
            .also { assertThat(shown.replace('\n', ' ')).isEqualTo(title) }
    }

    /** Every action at least 48 dp wide. */
    private fun AndroidComposeUiTest<ComponentActivity>.assertTouchTargets() {
        val dp = activity!!.resources.displayMetrics.density
        val widths = titles.map { res ->
            onNode(hasText(activity!!.getString(res)) and hasClickAction()).fetchSemanticsNode().boundsInRoot.width / dp
        }
        assertWithMessage("the actions' widths in dp $widths").that(widths.min()).isAtLeast(48f - 0.5f)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.layoutOf(title: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        onNodeWithText(title, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }
}
