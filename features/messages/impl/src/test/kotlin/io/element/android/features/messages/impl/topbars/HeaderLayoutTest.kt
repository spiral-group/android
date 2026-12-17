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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.MessagesMenuActions
import io.element.android.features.messages.impl.SharedHistoryIcon
import io.element.android.features.messages.impl.spiral.ui.HEADER_BADGES_TAG
import io.element.android.features.messages.impl.spiral.ui.HeaderLine
import io.element.android.features.messages.impl.spiral.ui.SpiralHeaderSubtitle
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.features.roomcall.api.aStandByCallState
import io.element.android.features.roomcall.api.anOngoingCallState
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.anAvatarData
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.spiralrules.presence.PresenceText
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/**
 * The operator's rule (2026-12-12, as iOS's RoomHeaderLayoutTests): nothing in the room header overlaps. Back and the call buttons keep
 * their size; the name and its status line take only the space between them and end in an ellipsis there. Checked for a group with
 * two long names typing, a very long name, «Connecting…», at 200 % text, 320 dp wide, and right to left.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeaderLayoutTest : RobolectricTest() {
    private data class Case(
        val name: String,
        val roomName: String,
        val line: HeaderLine,
        val callState: RoomCallState,
        val identity: IdentityState? = null,
    )

    private val cases = listOf(
        Case(
            name = "a group with two long names typing",
            roomName = "Design team",
            line = HeaderLine.Typing(listOf("Alexandra Kowalczyk-Wiśniewska", "Bartholomew Fitzgerald-Montgomery")),
            callState = aStandByCallState(canStartCall = true, isDM = false),
        ),
        Case(
            name = "a very long room name",
            roomName = "The very long name of a room that never ends because somebody liked to type a lot",
            line = HeaderLine.Members(1234),
            callState = aStandByCallState(canStartCall = true, isDM = false),
            identity = IdentityState.Verified,
        ),
        Case(
            name = "a 1:1 chat with a very long name and both call buttons",
            roomName = "Maximilian Alexander Konstantin von Hohenzollern-Sigmaringen",
            line = HeaderLine.PresenceLine(PresenceText.Online),
            callState = aStandByCallState(canStartCall = true, isDM = true),
        ),
        Case(
            name = "connecting in a 1:1 chat",
            roomName = "Alexandra Kowalczyk",
            line = HeaderLine.Connecting,
            callState = aStandByCallState(canStartCall = true, isDM = true),
        ),
        Case(
            name = "a group with an ongoing call's Join",
            roomName = "The very long name of a room with a call going on in it right now",
            line = HeaderLine.Typing(listOf("Alexandra Kowalczyk-Wiśniewska", "Bartholomew Fitzgerald-Montgomery", "Carol")),
            callState = anOngoingCallState(canJoinCall = true),
        ),
    )

    @Test
    fun `at 411 dp the title never meets back or the call buttons`() = checkAll(width = 411.dp, fontScale = 1f)

    @Test
    fun `at 320 dp the title never meets back or the call buttons`() = checkAll(width = 320.dp, fontScale = 1f)

    @Test
    fun `at 200 percent text the title never meets back or the call buttons`() = checkAll(width = 411.dp, fontScale = 2f)

    @Test
    fun `at 200 percent text and 320 dp the title never meets back or the call buttons`() = checkAll(width = 320.dp, fontScale = 2f)

    @Test
    fun `the identity badge sits after the name on its line, whatever the text size and direction`() {
        val cases = listOf(
            Case(
                name = "a verified 1:1 chat",
                roomName = "Amara Okafor",
                line = HeaderLine.PresenceLine(PresenceText.Online),
                callState = aStandByCallState(canStartCall = true, isDM = true),
                identity = IdentityState.Verified,
            ),
            Case(
                name = "a verified 1:1 chat with a very long name",
                roomName = "Maximilian Alexander Konstantin von Hohenzollern-Sigmaringen",
                line = HeaderLine.PresenceLine(PresenceText.Online),
                callState = aStandByCallState(canStartCall = true, isDM = true),
                identity = IdentityState.Verified,
            ),
        )
        listOf(1f, 2f).forEach { fontScale ->
            cases.forEach { case ->
                LayoutDirection.entries.forEach { direction ->
                    runAndroidComposeUiTest<ComponentActivity> {
                        setHeader(case, direction, fontScale, 411.dp)
                        val where = "${case.name}, $direction, ×$fontScale"
                        val badges = onNodeWithTag(HEADER_BADGES_TAG, useUnmergedTree = true).getBoundsInRoot()
                        val name = onNode(hasText(case.roomName), useUnmergedTree = true).getBoundsInRoot()
                        val line = onNode(hasText("online", ignoreCase = true), useUnmergedTree = true).getBoundsInRoot()
                        val title = onNode(isHeading()).getBoundsInRoot()
                        assertWithMessage("$where: the badge is drawn").that(badges.right > badges.left).isTrue()
                        assertWithMessage("$where: the badge stays in the title").that(title.contains(badges)).isTrue()
                        val middle = (badges.top + badges.bottom) / 2
                        assertWithMessage("$where: the badge is on the name's line").that(middle in name.top..name.bottom).isTrue()
                        assertWithMessage("$where: the badge is above the presence line").that(badges.bottom <= line.top).isTrue()
                    }
                }
            }
        }
    }

    @Test
    fun `without a badge nothing follows the name`() = runAndroidComposeUiTest<ComponentActivity> {
        setHeader(cases.first(), LayoutDirection.Ltr, fontScale = 1f, width = 411.dp)
        assertWithMessage("a badge row with no badge").that(onAllNodesWithTag(HEADER_BADGES_TAG, useUnmergedTree = true).fetchSemanticsNodes()).isEmpty()
    }

    private fun checkAll(width: Dp, fontScale: Float) {
        cases.forEach { case ->
            LayoutDirection.entries.forEach { direction ->
                runAndroidComposeUiTest<ComponentActivity> {
                    setHeader(case, direction, fontScale, width)
                    assertNoOverlap("${case.name}, $direction, $width, ×$fontScale")
                }
            }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.assertNoOverlap(where: String) {
        val title = onNode(isHeading()).getBoundsInRoot()
        val bar = onNodeWithTag(BAR_TAG).getBoundsInRoot()
        assertWithMessage("$where: the title leaves the bar").that(title.left >= bar.left && title.right <= bar.right).isTrue()
        val nodes = onAllNodes(hasClickAction() and !isHeading()).fetchSemanticsNodes()
        val buttons = nodes.map { node ->
            val bounds = node.boundsInRoot
            with(density) { DpRect(bounds.left.toDp(), bounds.top.toDp(), bounds.right.toDp(), bounds.bottom.toDp()) }
        }
        // Back and at least one call action
        assertWithMessage("$where: the buttons").that(buttons.size).isAtLeast(2)
        buttons.forEachIndexed { index, button ->
            val name = nodes[index].config.getOrNull(SemanticsProperties.ContentDescription)
            // What a finger hits: Material's icon button draws 40 dp and takes touches on 48
            val touch = nodes[index].touchBoundsInRoot
            assertWithMessage("$where: $name keeps its width").that(with(density) { touch.width.toDp() }).isAtLeast(48.dp)
            assertWithMessage("$where: $name keeps its height").that(with(density) { touch.height.toDp() }).isAtLeast(48.dp)
            assertWithMessage("$where: the title meets $name").that(title.overlaps(button)).isFalse()
        }
        // Every text of the title, measured unclipped: a text drawn past its row would still be caught
        onAllNodes(hasText, useUnmergedTree = true).fetchSemanticsNodes().indices.forEach { index ->
            val text = onAllNodes(hasText, useUnmergedTree = true)[index]
            val bounds = text.getUnclippedBoundsInRoot()
            if (buttons.any { it.contains(bounds) }) return@forEach
            buttons.forEach { button ->
                assertWithMessage("$where: «${text.fetchSemanticsNode().config[SemanticsProperties.Text]}» meets a button")
                    .that(bounds.overlaps(button))
                    .isFalse()
            }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setHeader(case: Case, direction: LayoutDirection, fontScale: Float, width: Dp) {
        setContent {
            ElementTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides direction,
                    LocalDensity provides Density(LocalDensity.current.density, fontScale = fontScale),
                ) {
                    Box(Modifier.width(width).testTag(BAR_TAG)) {
                        MessagesViewTopBar(
                            roomName = case.roomName,
                            roomAvatar = anAvatarData(name = case.roomName, size = AvatarSize.TimelineRoom),
                            isTombstoned = false,
                            heroes = persistentListOf(),
                            dmUserIdentityState = case.identity,
                            sharedHistoryIcon = SharedHistoryIcon.NONE,
                            dmUserStatus = null,
                            onRoomDetailsClick = {},
                            onBackClick = {},
                            isDm = (case.callState as? RoomCallState.StandBy)?.isDM == true,
                            subtitle = { SpiralHeaderSubtitle(case.line) },
                            menuActions = { MessagesMenuActions(roomCallState = case.callState, onJoinCallClick = {}) },
                        )
                    }
                }
            }
        }
        waitForIdle()
    }

    private val hasText = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)

    private fun DpRect.overlaps(other: DpRect) = left < other.right && other.left < right && top < other.bottom && other.top < bottom

    private fun DpRect.contains(other: DpRect) = other.left >= left && other.right <= right && other.top >= top && other.bottom <= bottom

    private companion object {
        const val BAR_TAG = "header-bar"
    }
}
