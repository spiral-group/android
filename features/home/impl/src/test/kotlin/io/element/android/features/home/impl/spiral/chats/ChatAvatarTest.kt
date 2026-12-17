/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.home.impl.spiral.chats

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.features.home.impl.model.anInviteSender
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.utils.CommonDrawables
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** What is drawn of the avatars of Chats, 1 px for each dp. A row's avatar is at 16, 11. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatAvatarTest : RobolectricTest() {
    private val picture = AvatarData(id = "@assistant-olena:server", name = "Olena", url = "url", size = AvatarSize.RoomListItem)

    @Test
    fun `an agent's own picture has no badge in Chats`() {
        val agent = draw { ChatRowAvatar(aRow(picture)) }
        val person = draw { ChatRowAvatar(aRow(picture.copy(id = "@olena:server"))) }
        assertThat(agent.differsFrom(person)).isFalse()
    }

    @Test
    fun `the online dot is drawn, and not on a room that moved`() {
        val quiet = draw { ChatRowAvatar(aRow(picture)) }
        assertThat(draw { ChatRowAvatar(aRow(picture, isOnline = true)) }.differsFrom(quiet)).isTrue()
        val moved = draw { ChatRowAvatar(aRow(picture, isTombstoned = true)) }
        assertThat(draw { ChatRowAvatar(aRow(picture, isTombstoned = true, isOnline = true)) }.differsFrom(moved)).isFalse()
    }

    @Test
    fun `an invite's picture is hidden when invites' pictures are`() {
        val invite = aChatRowState(
            aRoomListRoomSummary(
                displayType = RoomSummaryDisplayType.INVITE,
                isDm = true,
                inviteSender = anInviteSender(userId = UserId("@olena:server")),
                avatarData = picture.copy(id = "!roomId:domain"),
            )
        )
        val shown = draw { ChatRowAvatar(invite) }
        val hidden = draw { ChatRowAvatar(invite, hideImage = true) }
        val letter = draw { ChatRowAvatar(invite.copy(summary = invite.summary.copy(avatarData = invite.summary.avatarData.copy(url = null)))) }
        assertThat(hidden.differsFrom(letter)).isFalse()
        assertThat(hidden.differsFrom(shown)).isTrue()
        val row = draw { InviteRow(row = invite, hideAvatars = true, onClick = {}, onAcceptClick = {}, onDeclineClick = {}) }
        // The same inside the row, but for the gradient's dither
        assertThat((0 until 52).all { x -> row[16 + x, 11 + 26].isLike(hidden[x, 26]) }).isTrue()
    }

    private fun aRow(hero: AvatarData, isOnline: Boolean = false, isTombstoned: Boolean = false) = aChatRowState(
        summary = aRoomListRoomSummary(isDm = true, isDirect = true, heroes = listOf(hero), isTombstoned = isTombstoned),
        onlinePeople = if (isOnline) setOf(UserId(hero.id)) else emptySet(),
    )

    private fun Color.isLike(other: Color): Boolean =
        listOf(red to other.red, green to other.green, blue to other.blue).all { (a, b) -> abs(a - b) < 0.04f }

    private fun PixelMap.differsFrom(other: PixelMap): Boolean =
        width != other.width || height != other.height || (0 until width).any { x -> (0 until height).any { y -> this[x, y] != other[x, y] } }

    private fun draw(content: @Composable () -> Unit): PixelMap {
        var pixels: PixelMap? = null
        runAndroidComposeUiTest<ComponentActivity> {
            setSafeContent {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ElementPreview(drawableFallbackForImages = CommonDrawables.sample_avatar) {
                        Box(modifier = Modifier.width(320.dp)) {
                            Box(modifier = Modifier.testTag("content")) { content() }
                        }
                    }
                }
            }
            waitForIdle()
            pixels = onNodeWithTag("content").captureToImage().toPixelMap()
        }
        return pixels!!
    }
}
