/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.roomdetails.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomdetails.impl.RoomDetailsType
import io.element.android.features.roomdetails.impl.aDmRoomDetailsState
import io.element.android.features.roomdetails.impl.aDmRoomMember
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiralrules.presence.Presence
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.Instant

/** W10 § 7.2 (406), § 7.5: the hero's line under a direct chat's name: a person's presence; an agent's role, then its presence. */
@Config(qualifiers = "h2048dp")
class SpiralRoomDetailsPresenceTest : RobolectricTest() {
    private val olena = UserId("@olena:spiral.md")
    private val assistant = UserId("@assistant-me:spiral.md")

    @Test
    fun `a person's hero says they are online`() = runAndroidComposeUiTest<ComponentActivity> {
        show(olena, anOnlinePresence())
        onNodeWithText("online").assertIsDisplayed()
    }

    @Test
    fun `a person's hero says when they were last seen`() = runAndroidComposeUiTest<ComponentActivity> {
        show(
            olena,
            anOnlinePresence().copy(
                state = Presence.State.Offline,
                currentlyActive = false,
                lastActiveAgoMillis = null,
                lastSeenBucket = Presence.LastSeenBucket.WithinWeek
            )
        )
        onNodeWithText("last seen within a week").assertIsDisplayed()
    }

    @Test
    fun `an agent's hero gives its role, then its presence`() = runAndroidComposeUiTest<ComponentActivity> {
        show(assistant, anOnlinePresence(isAgent = true))
        onNodeWithText("Assistant").assertIsDisplayed()
        onNodeWithText("online").assertIsDisplayed()
    }

    @Test
    fun `the owner's paused agent reads Paused`() = runAndroidComposeUiTest<ComponentActivity> {
        show(assistant, anOnlinePresence(isAgent = true).copy(isAgentPaused = true))
        onNodeWithText("Paused").assertIsDisplayed()
        onAllNodes(hasText("online")).assertCountEquals(0)
    }

    @Test
    fun `an agent that isn't online has its role only, no last seen`() = runAndroidComposeUiTest<ComponentActivity> {
        val offline = Presence(
            state = Presence.State.Offline,
            lastActiveAgoMillis = 13 * 60_000L,
            currentlyActive = false,
            lastSeenBucket = null,
            receivedAt = Instant.now(),
            isAgent = true,
        )
        show(assistant, offline)
        onNodeWithText("Assistant").assertIsDisplayed()
        onAllNodes(hasText("last seen", substring = true)).assertCountEquals(0)
        onAllNodes(hasText("online")).assertCountEquals(0)
    }

    @Test
    fun `nothing below a person's hero moves when their presence comes`() = runAndroidComposeUiTest<ComponentActivity> {
        var presence by mutableStateOf<Presence?>(null)
        show(olena) { presence }
        val before = textTops(leftOut = "online")
        presence = anOnlinePresence()
        onNodeWithText("online").assertIsDisplayed()
        assertThat(textTops(leftOut = "online")).isEqualTo(before)
    }

    @Test
    fun `nothing below an agent's hero moves when its answer leaves nothing to say`() = runAndroidComposeUiTest<ComponentActivity> {
        var presence by mutableStateOf<Presence?>(null)
        show(assistant) { presence }
        val before = textTops(leftOut = "")
        presence = Presence(
            state = Presence.State.Offline,
            lastActiveAgoMillis = 13 * 60_000L,
            currentlyActive = false,
            lastSeenBucket = null,
            receivedAt = Instant.now(),
            isAgent = true,
        )
        waitForIdle()
        assertThat(textTops(leftOut = "")).isEqualTo(before)
    }

    @Test
    fun `the blank line holding a person's presence says nothing`() = runAndroidComposeUiTest<ComponentActivity> {
        show(olena, null)
        onAllNodes(hasText(" "), useUnmergedTree = true).assertCountEquals(0)
    }

    /** Where each line of text starts, by its text, the [left out] one aside. */
    private fun AndroidComposeUiTest<ComponentActivity>.textTops(leftOut: String): Map<String, Float> {
        waitForIdle()
        return onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.Text].joinToString() to it.boundsInRoot.top }
            .filter { (text, _) -> text != leftOut }
            .toMap()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.show(other: UserId, presence: Presence?) = show(other) { presence }

    private fun AndroidComposeUiTest<ComponentActivity>.show(other: UserId, presence: () -> Presence?) {
        val details = aDmRoomDetailsState().copy(roomType = RoomDetailsType.Dm(otherMember = aDmRoomMember(userId = other)))
        setContent {
            SpiralRoomDetailsView(
                state = aSpiralRoomDetailsState(details, presence = presence()),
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
}
