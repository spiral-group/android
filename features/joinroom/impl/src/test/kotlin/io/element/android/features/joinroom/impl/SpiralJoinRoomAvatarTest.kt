/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.joinroom.impl

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.spiral.AgentAvatarPalette
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.ui.model.InviteSender
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** An invite to a chat with one is drawn as in Chats. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h800dp-mdpi")
class SpiralJoinRoomAvatarTest : RobolectricTest() {
    @Test
    fun `an invite to a chat with one is who sent it`() {
        val invite = aLoadedContentState(details = aLoadedDetailsRoom(isDm = true), joinAuthorisationStatus = invitedBy("@assistant-olena:server"))
        assertThat(invite.spiralAvatarData(AvatarSize.RoomPreviewHeader).id).isEqualTo("@assistant-olena:server")
        assertThat((invite.spiralAvatarType() as AvatarType.Room).isPerson).isTrue()
    }

    @Test
    fun `an invite to a group, and a room without an invite, are the room`() {
        val group = aLoadedContentState(joinAuthorisationStatus = invitedBy("@assistant-olena:server"))
        assertThat(group.spiralAvatarData(AvatarSize.RoomPreviewHeader).id).isEqualTo(group.roomId.value)
        assertThat((group.spiralAvatarType() as AvatarType.Room).isPerson).isFalse()
        val dm = aLoadedContentState(details = aLoadedDetailsRoom(isDm = true))
        assertThat(dm.spiralAvatarData(AvatarSize.RoomPreviewHeader).id).isEqualTo(dm.roomId.value)
    }

    @Test
    fun `the screen draws a person round and a group square, and an agent's invite as the agent`() {
        val person = draw(aLoadedContentState(details = aLoadedDetailsRoom(isDm = true)))
        val group = draw(aLoadedContentState(details = aLoadedDetailsRoom(isDm = false)))
        // All that differs are the corners of the avatar
        val corners = person.differencesFrom(group)
        assertThat(corners).isNotEmpty()
        val size = AvatarSize.RoomPreviewHeader.dp.value.toInt()
        val left = corners.minOf { it.first }
        val top = corners.minOf { it.second }
        assertThat(corners.maxOf { it.first } - left).isAtMost(size)
        assertThat(corners.maxOf { it.second } - top).isAtMost(size)

        val invite = { id: String -> draw(aLoadedContentState(details = aLoadedDetailsRoom(isDm = true), joinAuthorisationStatus = invitedBy(id))) }
        val gradientTop = AgentAvatarPalette.gradient("@assistant-olena:server", isLight = true).top
        assertThat(invite("@assistant-olena:server")[left + size / 2, top + 2].isLike(gradientTop)).isTrue()
        assertThat(invite("@olena:server")[left + size / 2, top + 2].isLike(gradientTop)).isFalse()
    }

    private fun invitedBy(id: String) = JoinAuthorisationStatus.IsInvited(
        inviteData = anInviteData(isDm = true),
        inviteSender = InviteSender(
            userId = UserId(id),
            displayName = "Olena",
            avatarData = AvatarData(id = "!room:server", name = "Olena", size = AvatarSize.RoomPreviewInviter),
            membershipChangeReason = null,
        ),
    )

    private fun draw(content: ContentState): PixelMap {
        var pixels: PixelMap? = null
        runAndroidComposeUiTest<ComponentActivity> {
            setSafeContent {
                JoinRoomView(
                    state = aJoinRoomState(contentState = content),
                    onBackClick = {},
                    onJoinSuccess = {},
                    onKnockSuccess = {},
                    onForgetSuccess = {},
                    onCancelKnockSuccess = {},
                    onDeclineInviteAndBlockUser = {},
                )
            }
            waitForIdle()
            pixels = onRoot().captureToImage().toPixelMap()
        }
        return pixels!!
    }

    private fun PixelMap.differencesFrom(other: PixelMap): List<Pair<Int, Int>> =
        (0 until width).flatMap { x -> (0 until height).map { y -> x to y } }.filter { (x, y) -> this[x, y] != other[x, y] }

    private fun Color.isLike(other: Color): Boolean =
        listOf(red to other.red, green to other.green, blue to other.blue).all { (a, b) -> abs(a - b) < 0.04f }
}
