/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.roomdetails.impl.members

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.user.DisplayedStatus
import io.element.android.libraries.matrix.api.user.UserStatus
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

/**
 * A banned member's profile is hidden, as iOS's RoomMembersListScreenMemberCell has it: the row, its status and what a screen reader
 * hears (the identity warning included) give the Matrix ID only, never the name the person chose.
 */
class SpiralBannedMemberRowTest : RobolectricTest() {
    private val navigator = object : RoomMemberListNavigator {
        override fun exitRoomMemberList() = Unit
        override fun openRoomMemberDetails(roomMemberId: UserId) = Unit
        override fun openInviteMembers() = Unit
    }

    @Test
    fun `a banned member with a reset identity is said by the Matrix ID only`() = runAndroidComposeUiTest<ComponentActivity> {
        val president = aRoomMember(
            userId = UserId("@fake:server.org"),
            displayName = "President",
            membership = RoomMembershipState.BAN,
            displayedStatus = DisplayedStatus.UserSet(UserStatus(emoji = "👑", text = "In charge")),
        )
        val members = RoomMembers(
            invited = persistentListOf(),
            joined = persistentListOf(),
            banned = persistentListOf(RoomMemberWithIdentityState(president, IdentityState.VerificationViolation, isInCall = false)),
        )
        setContent {
            RoomMemberListView(
                state = aRoomMemberListState(roomMembers = AsyncData.Success(members), selectedSection = SelectedSection.BANNED),
                navigator = navigator,
            )
        }

        val warning = activity!!.getString(CommonStrings.crypto_identity_change_profile_pin_violation, "@fake:server.org")
        onNode(hasContentDescription(warning), useUnmergedTree = true).assertExists()
        val said = onAllNodes(isRoot().not(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        }
        assertThat(said.filter { "President" in it || "👑" in it || "In charge" in it }).isEmpty()
    }
}
