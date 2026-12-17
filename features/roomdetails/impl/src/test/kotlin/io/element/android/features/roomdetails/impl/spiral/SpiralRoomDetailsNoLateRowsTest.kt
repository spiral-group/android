/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.roomdetails.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.roomdetails.impl.RoomDetailsState
import io.element.android.features.roomdetails.impl.RoomDetailsType
import io.element.android.features.roomdetails.impl.RoomTopicState
import io.element.android.features.roomdetails.impl.aDmLoadingRoomDetailsState
import io.element.android.features.roomdetails.impl.aDmRoomMember
import io.element.android.features.roomdetails.impl.aRoomDetailsState
import io.element.android.features.roomdetails.impl.aRoomNotificationSettings
import io.element.android.features.userprofile.shared.aUserProfileState
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The operator's rule for room details (A16-2; the walk saw Mute and Invite come late and the page jump), as one rule: every state that
 * can follow the first frame has the same height in every slot, so what is on screen in the first frame keeps its position. Where an
 * outcome is unknown, its slot reserves the larger of its possible heights. Checked for every first frame with something unknown,
 * against every outcome it can have.
 */
@Config(qualifiers = "h4000dp")
class SpiralRoomDetailsNoLateRowsTest : RobolectricTest() {
    private class Case(val name: String, val first: SpiralRoomDetailsState, val outcomes: List<Pair<String, SpiralRoomDetailsState>>)

    private val readMode = aRoomNotificationSettings(mode = RoomNotificationMode.ALL_MESSAGES, isDefault = true)
    private val muted = aRoomNotificationSettings(mode = RoomNotificationMode.MUTE, isDefault = false)

    private fun cases(): List<Case> {
        // A group whose rights, mode, encryption and report answer are all still being read when its rows are first drawn
        val group = aRoomDetailsState(roomTopic = RoomTopicState.Hidden, pinnedMessagesCount = null, canShowSecurityAndPrivacy = false)
            .copy(arePermissionsKnown = false, roomNotificationSettings = null, displayRolesAndPermissionsSettings = false)
        val groupOutcomes = listOf(true, false).flatMap { rights ->
            listOf(true, false).flatMap { encrypted ->
                listOf(true, false).map { report ->
                    "rights=$rights encrypted=$encrypted report=$report" to aSpiralRoomDetailsState(
                        group.copy(
                            arePermissionsKnown = true,
                            canInvite = rights,
                            displayRolesAndPermissionsSettings = rights,
                            canShowSecurityAndPrivacy = rights,
                            roomTopic = if (rights) RoomTopicState.CanAddTopic else RoomTopicState.Hidden,
                            roomNotificationSettings = if (report) readMode else muted,
                            pinnedMessagesCount = 2,
                        ),
                        isEncrypted = encrypted,
                        canReportRoom = report,
                    )
                }
            }
        }
        // A one-to-one chat whose other member is still being read
        val dm = aDmLoadingRoomDetailsState().copy(roomNotificationSettings = null, roomTopic = RoomTopicState.Hidden)
        val daniel = UserId("@daniel:domain.com")
        // A chat with an agent whose owner is still being read
        val assistant = UserId("@assistant-me:spiral.md")
        val agentChat = aDmLoadingRoomDetailsState().copy(
            heroes = persistentListOf(MatrixUser(assistant, displayName = "My assistant")),
            roomType = RoomDetailsType.Dm(aDmRoomMember(userId = assistant)),
            isDmMemberLoading = false,
            dmOtherMemberDetailsState = aUserProfileState(userId = assistant),
            roomNotificationSettings = readMode,
            offersLeave = false,
        )
        fun agentChat(topic: RoomTopicState, offersLeave: Boolean): RoomDetailsState = agentChat.copy(roomTopic = topic, offersLeave = offersLeave)
        val longTopic = RoomTopicState.ExistingTopic("An assistant that helps with everything, whose topic is long enough for three lines and more.")
        return listOf(
            Case("group, before the rights", aSpiralRoomDetailsState(group, isEncrypted = null, canReportRoom = null, showsBody = false), groupOutcomes),
            Case("group, a slow read", aSpiralRoomDetailsState(group, isEncrypted = null, canReportRoom = null), groupOutcomes),
            Case(
                "one-to-one chat, its member read",
                aSpiralRoomDetailsState(dm),
                listOf(
                    "a person" to aSpiralRoomDetailsState(
                        dm.copy(
                            roomType = RoomDetailsType.Dm(otherMember = aDmRoomMember(userId = daniel)),
                            isDmMemberLoading = false,
                            offersLeave = true,
                            dmOtherMemberDetailsState = aUserProfileState(userId = daniel),
                            roomNotificationSettings = readMode,
                        )
                    ),
                    "nobody left in it" to aSpiralRoomDetailsState(dm.copy(isDmMemberLoading = false, offersLeave = false, roomNotificationSettings = muted)),
                ),
            ),
            Case(
                "chat with an agent without a topic, its owner read",
                aSpiralRoomDetailsState(agentChat(RoomTopicState.Hidden, false), ownAgent = OwnAgentSlot.Reading, isLeaveReading = true),
                listOf(
                    "the person's own" to
                        aSpiralRoomDetailsState(agentChat(RoomTopicState.Hidden, false), ownAgent = OwnAgentSlot.Own(AgentId.of("pa-1"), assistant)),
                    "someone else's, without a topic" to aSpiralRoomDetailsState(agentChat(RoomTopicState.Hidden, true)),
                    "a failed read" to aSpiralRoomDetailsState(agentChat(RoomTopicState.Hidden, false)),
                ),
            ),
            Case(
                "chat with an agent with a topic, its owner read",
                aSpiralRoomDetailsState(agentChat(longTopic, false), ownAgent = OwnAgentSlot.Reading, isLeaveReading = true),
                listOf(
                    "the person's own" to aSpiralRoomDetailsState(agentChat(longTopic, false), ownAgent = OwnAgentSlot.Own(AgentId.of("pa-1"), assistant)),
                    "someone else's" to aSpiralRoomDetailsState(agentChat(longTopic, true)),
                ),
            ),
        )
    }

    @Test
    fun `every state that can follow the first frame has the same height in every slot`() = assertNoLateRows()

    // The action row gives each title its longest word's width: in Ukrainian «Налаштування» is wider than «Вимкнути звук»'s words
    @Config(qualifiers = "uk-h4000dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun `in Ukrainian, with real fonts, every state that can follow the first frame has the same height in every slot`() = assertNoLateRows()

    private fun assertNoLateRows() = runAndroidComposeUiTest<ComponentActivity> {
        val run = mutableIntStateOf(0)
        val state = mutableStateOf(cases().first().first)
        setContent {
            key(run.intValue) {
                SpiralRoomDetailsView(
                    state = state.value,
                    goBack = {},
                    onActionClick = {},
                    onShareRoom = {},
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
        cases().forEach { case ->
            case.outcomes.forEach { (outcome, next) ->
                // A page drawn afresh from this first frame
                state.value = case.first
                run.intValue++
                waitForIdle()
                val before = layout()
                state.value = next
                waitForIdle()
                val after = layout()
                val what = "${case.name} → $outcome"
                before.positions.forEach { (key, at) ->
                    after.positions[key]?.let { assertWithMessage("$what moved «$key»").that(it).isEqualTo(at) }
                }
                SLOTS.forEach { slot ->
                    val height = before.heights[slot] ?: return@forEach
                    if (slot == SpiralRoomDetailsTags.END && next.end == noEnd) {
                        // The last section, once none of its rows is there, goes: nothing is below it to move
                        assertWithMessage("$what: the empty end section").that(after.heights[slot]).isNull()
                    } else {
                        assertWithMessage("$what: the height of $slot").that(after.heights[slot]).isEqualTo(height)
                    }
                }
            }
        }
    }

    private class Layout(val positions: Map<String, Offset>, val heights: Map<String, Float>)

    /** Where every node with a tag, a text or a description starts, and how high the page's slots are. */
    private fun AndroidComposeUiTest<ComponentActivity>.layout(): Layout {
        val positions = mutableMapOf<String, Offset>()
        val heights = mutableMapOf<String, Float>()
        fun visit(node: SemanticsNode) {
            // What a slot only measures is never placed: neither seen nor read
            if (!node.layoutInfo.isPlaced) return
            val config = node.config
            val tag = config.getOrNull(SemanticsProperties.TestTag)
            val key = tag
                ?: config.getOrNull(SemanticsProperties.Text)?.joinToString()
                ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            if (key != null) {
                var unique = key
                var n = 1
                while (unique in positions) unique = "$key#${n++}"
                positions[unique] = node.boundsInRoot.topLeft
            }
            if (tag != null && tag in SLOTS) heights[tag] = node.boundsInRoot.height
            node.children.forEach(::visit)
        }
        visit(onRoot(useUnmergedTree = true).fetchSemanticsNode())
        return Layout(positions, heights)
    }

    private companion object {
        val noEnd = RoomEnd(EndRow.Hidden, EndRow.Hidden, EndRow.Hidden)
        val SLOTS = listOf(
            SpiralRoomDetailsTags.ACTIONS,
            SpiralRoomDetailsTags.INFO,
            SpiralRoomDetailsTags.MEMBERS,
            SpiralRoomDetailsTags.NOTIFICATIONS,
            SpiralRoomDetailsTags.SECURITY,
            SpiralRoomDetailsTags.END,
        )
    }
}
