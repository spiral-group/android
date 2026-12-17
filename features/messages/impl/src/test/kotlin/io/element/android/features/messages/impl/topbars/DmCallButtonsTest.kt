/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.topbars

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.MessagesMenuActions
import io.element.android.features.messages.impl.SharedHistoryIcon
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.features.roomcall.api.aStandByCallState
import io.element.android.features.roomcall.api.anOngoingCallState
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.anAvatarData
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/**
 * P2, the operator's decision of 2026-12-12 (replaces decision 344 for 1:1 chats only): a 1:1 chat's header shows a
 * phone and a camera button, one tap each and no menu; a group keeps its single call button; an ongoing call shows
 * Join; no new strings. «1:1» is what the call state says (`RoomCallState.StandBy.isDM`, from the SDK's is_dm).
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DmCallButtonsTest : RobolectricTest() {
    private val oneToOne = aStandByCallState(canStartCall = true, isDM = true)
    private val group = aStandByCallState(canStartCall = true, isDM = false)

    // Row 1
    @Test
    fun `a 1-1 chat shows a phone and a camera button and no menu`() = runAndroidComposeUiTest<ComponentActivity> {
        setHeader(oneToOne)
        onNodeWithContentDescription(voiceLabel()).assertIsDisplayed().assertIsEnabled()
        onNodeWithContentDescription(videoLabel()).assertIsDisplayed().assertIsEnabled()
        // No generic «Start a call» button that would open a voice/video menu
        onAllNodesWithContentDescription(string(CommonStrings.a11y_start_call)).assertCountEquals(0)
    }

    // Row 2
    @Test
    fun `one tap on the phone starts a voice call`() = runAndroidComposeUiTest<ComponentActivity> {
        val calls = mutableListOf<Boolean>()
        setHeader(oneToOne, onJoinCallClick = { calls += it })
        onNodeWithContentDescription(voiceLabel()).performClick()
        waitForIdle()
        assertThat(calls).containsExactly(true)
        assertNoMenuOpened()
    }

    // Row 3
    @Test
    fun `one tap on the camera starts a video call`() = runAndroidComposeUiTest<ComponentActivity> {
        val calls = mutableListOf<Boolean>()
        setHeader(oneToOne, onJoinCallClick = { calls += it })
        onNodeWithContentDescription(videoLabel()).performClick()
        waitForIdle()
        assertThat(calls).containsExactly(false)
        assertNoMenuOpened()
    }

    // Row 4
    @Test
    fun `a group keeps its single call button`() = runAndroidComposeUiTest<ComponentActivity> {
        setHeader(group)
        // No phone button beside it: a stray tap in a group would ring everyone
        onAllNodesWithContentDescription(voiceLabel()).assertCountEquals(0)
        onNode(isCallAction).assertIsDisplayed()
        onAllNodes(isCallAction).assertCountEquals(1)
    }

    // Row 4a (operator 2026-12-12, «Меню, як на iOS»)
    @Test
    fun `in a group the call button opens a menu and starts nothing`() = runAndroidComposeUiTest<ComponentActivity> {
        val calls = mutableListOf<Boolean>()
        setHeader(group, onJoinCallClick = { calls += it })
        onNodeWithContentDescription(startCallLabel()).assertIsEnabled().performClick()
        waitForIdle()
        assertThat(calls).isEmpty()
        onNodeWithText(string(CommonStrings.action_voice_call)).assertIsDisplayed()
        onNodeWithText(string(CommonStrings.action_video_call)).assertIsDisplayed()
    }

    // Row 4b
    @Test
    fun `in a group the menu's Voice call starts a voice call`() = runAndroidComposeUiTest<ComponentActivity> {
        val calls = mutableListOf<Boolean>()
        setHeader(group, onJoinCallClick = { calls += it })
        onNodeWithContentDescription(startCallLabel()).performClick()
        onNodeWithText(string(CommonStrings.action_voice_call)).performClick()
        waitForIdle()
        assertThat(calls).containsExactly(true)
    }

    // Row 4b
    @Test
    fun `in a group the menu's Video call starts a video call`() = runAndroidComposeUiTest<ComponentActivity> {
        val calls = mutableListOf<Boolean>()
        setHeader(group, onJoinCallClick = { calls += it })
        onNodeWithContentDescription(startCallLabel()).performClick()
        onNodeWithText(string(CommonStrings.action_video_call)).performClick()
        waitForIdle()
        assertThat(calls).containsExactly(false)
    }

    // Row 4c
    @Test
    fun `TalkBack names a group's call button and its menu items with existing labels`() = runAndroidComposeUiTest<ComponentActivity> {
        setHeader(group)
        // Announced as a drop-down, since a tap opens a choice and starts no call (review of P2, 2026-12-12)
        onNodeWithContentDescription(startCallLabel()).assert(isDropdown).assert(hasClick)
        // The video-only label belongs to the 1:1 camera, not to a group's button that opens a menu
        onAllNodesWithContentDescription(videoLabel()).assertCountEquals(0)
        onNodeWithContentDescription(startCallLabel()).performClick()
        onNodeWithText(string(CommonStrings.action_voice_call)).assert(hasClick)
        onNodeWithText(string(CommonStrings.action_video_call)).assert(hasClick)
    }

    // Row 4d
    @Test
    fun `an ongoing call in a group shows Join, not the menu button`() = runAndroidComposeUiTest<ComponentActivity> {
        setHeader(anOngoingCallState(canJoinCall = true, isAudioCall = false))
        onAllNodesWithContentDescription(startCallLabel()).assertCountEquals(0)
        onNodeWithText(string(CommonStrings.action_join)).assertIsDisplayed()
    }

    // Row 5
    @Test
    fun `an ongoing call in a 1-1 chat shows Join instead`() = runAndroidComposeUiTest<ComponentActivity> {
        val calls = mutableListOf<Boolean>()
        setHeader(anOngoingCallState(canJoinCall = true, isAudioCall = true), onJoinCallClick = { calls += it })
        onAllNodesWithContentDescription(voiceLabel()).assertCountEquals(0)
        onAllNodesWithContentDescription(videoLabel()).assertCountEquals(0)
        onNodeWithText(string(CommonStrings.action_join)).performClick()
        waitForIdle()
        assertThat(calls).containsExactly(true)
    }

    // Row 5
    @Test
    fun `an ongoing call in a group shows Join`() = runAndroidComposeUiTest<ComponentActivity> {
        val calls = mutableListOf<Boolean>()
        setHeader(anOngoingCallState(canJoinCall = true, isAudioCall = false), onJoinCallClick = { calls += it })
        onAllNodesWithContentDescription(videoLabel()).assertCountEquals(0)
        onNodeWithText(string(CommonStrings.action_join)).performClick()
        waitForIdle()
        assertThat(calls).containsExactly(false)
    }

    // Row 6
    @Test
    fun `a 1-1 chat that cannot be called shows both buttons disabled`() = runAndroidComposeUiTest<ComponentActivity> {
        val calls = mutableListOf<Boolean>()
        setHeader(aStandByCallState(canStartCall = false, isDM = true), onJoinCallClick = { calls += it })
        onNodeWithContentDescription(voiceLabel()).assertIsNotEnabled().performClick()
        onNodeWithContentDescription(videoLabel()).assertIsNotEnabled().performClick()
        waitForIdle()
        assertThat(calls).isEmpty()
    }

    // Row 8
    @Test
    fun `TalkBack names both buttons with the existing call labels`() = runAndroidComposeUiTest<ComponentActivity> {
        setHeader(oneToOne)
        // Each label is one button that TalkBack reaches by itself, not an icon inside another node
        onNodeWithContentDescription(voiceLabel()).assert(isButton).assert(hasClick)
        onNodeWithContentDescription(videoLabel()).assert(isButton).assert(hasClick)
        onAllNodesWithContentDescription(voiceLabel()).assertCountEquals(1)
        onAllNodesWithContentDescription(videoLabel()).assertCountEquals(1)
    }

    // Row 9
    @Test
    fun `both buttons have 48 dp touch targets`() = runAndroidComposeUiTest<ComponentActivity> {
        setHeader(oneToOne)
        listOf(voiceLabel(), videoLabel()).forEach { label ->
            onNodeWithContentDescription(label)
                .assertTouchWidthIsEqualTo(48.dp)
                .assertTouchHeightIsEqualTo(48.dp)
        }
    }

    // Row 10
    @Test
    fun `in LTR the phone comes before the camera`() = runAndroidComposeUiTest<ComponentActivity> {
        setHeader(oneToOne, layoutDirection = LayoutDirection.Ltr)
        val ltrPhone = onNodeWithContentDescription(voiceLabel()).getBoundsInRoot()
        val ltrCamera = onNodeWithContentDescription(videoLabel()).getBoundsInRoot()
        assertThat(ltrPhone.right).isAtMost(ltrCamera.left)
    }

    // Row 10
    @Test
    fun `in RTL the phone stays on the start side`() = runAndroidComposeUiTest<ComponentActivity> {
        setHeader(oneToOne, layoutDirection = LayoutDirection.Rtl)
        val rtlPhone = onNodeWithContentDescription(voiceLabel()).getBoundsInRoot()
        val rtlCamera = onNodeWithContentDescription(videoLabel()).getBoundsInRoot()
        // The start side is the right in RTL
        assertThat(rtlPhone.left).isAtLeast(rtlCamera.right)
    }

    // Row 11
    @Test
    fun `at 200 percent text and 320 dp both buttons and the name fit`() = runAndroidComposeUiTest<ComponentActivity> {
        setHeader(oneToOne, fontScale = 2f, width = BAR_WIDTH)
        val bar = onNodeWithTag(BAR_TAG).getBoundsInRoot()
        listOf(voiceLabel(), videoLabel()).forEach { label ->
            val button = onNodeWithContentDescription(label).assertIsDisplayed().getBoundsInRoot()
            // Whole, inside the bar, at its full size
            assertThat(button.left).isAtLeast(bar.left)
            assertThat(button.right).isAtMost(bar.right)
            assertThat(button.right - button.left).isAtLeast(40.dp)
        }
        val name = onNodeWithText(ROOM_NAME, useUnmergedTree = true).assertIsDisplayed().getBoundsInRoot()
        // Readable: at least a quarter of the bar is left for the name beside back, avatar and the two buttons
        assertThat(name.right - name.left).isAtLeast(BAR_WIDTH / 4)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.assertNoMenuOpened() {
        onAllNodesWithText(string(CommonStrings.action_voice_call)).assertCountEquals(0)
        onAllNodesWithText(string(CommonStrings.action_video_call)).assertCountEquals(0)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setHeader(
        roomCallState: RoomCallState,
        onJoinCallClick: (Boolean) -> Unit = {},
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        fontScale: Float = 1f,
        width: Dp = 411.dp,
    ) {
        setContent {
            ElementTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides layoutDirection,
                    LocalDensity provides Density(LocalDensity.current.density, fontScale = fontScale),
                ) {
                    Box(Modifier.width(width).testTag(BAR_TAG)) {
                        MessagesViewTopBar(
                            roomName = ROOM_NAME,
                            roomAvatar = anAvatarData(name = ROOM_NAME, size = AvatarSize.TimelineRoom),
                            isTombstoned = false,
                            heroes = persistentListOf(),
                            dmUserIdentityState = null,
                            sharedHistoryIcon = SharedHistoryIcon.NONE,
                            dmUserStatus = null,
                            onRoomDetailsClick = {},
                            onBackClick = {},
                            isDm = (roomCallState as? RoomCallState.StandBy)?.isDM == true,
                            menuActions = {
                                MessagesMenuActions(
                                    roomCallState = roomCallState,
                                    onJoinCallClick = onJoinCallClick,
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.string(id: Int) = activity!!.getString(id)
    private fun AndroidComposeUiTest<ComponentActivity>.voiceLabel() = string(CommonStrings.a11y_start_voice_call)
    private fun AndroidComposeUiTest<ComponentActivity>.videoLabel() = string(CommonStrings.a11y_start_video_call)
    private fun AndroidComposeUiTest<ComponentActivity>.startCallLabel() = string(CommonStrings.a11y_start_call)

    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
    private val isDropdown = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList)
    private val hasClick = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)

    /** Any clickable button or drop-down in the header's actions that isn't back: the call action, whatever it is drawn as. */
    private val isCallAction = isButton or isDropdown and hasClick and SemanticsMatcher("is neither back nor the room name") { node ->
        val labels = node.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }.orEmpty()
        val isBack = labels.any { it.contains("back", ignoreCase = true) }
        val isTitle = node.config.getOrElseNullable(SemanticsProperties.Heading) { null } != null
        !isBack && !isTitle
    }

    private companion object {
        const val ROOM_NAME = "Alexandra Kowalczyk"
        const val BAR_TAG = "p2-header-bar"
        val BAR_WIDTH = 320.dp
    }
}
