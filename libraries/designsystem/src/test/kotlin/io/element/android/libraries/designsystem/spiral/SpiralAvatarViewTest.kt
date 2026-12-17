/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.designsystem.spiral

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.Theme
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.utils.CommonDrawables
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** What is drawn, at 52 dp and 1 px for each. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpiralAvatarViewTest : RobolectricTest() {
    private val room = AvatarData(id = "!room:server", name = "Room", size = AvatarSize.RoomListItem)
    private val bob = AvatarData(id = "@bob:server", name = "Bob", size = AvatarSize.RoomListItem)
    private val carol = bob.copy(id = "@carol:server")
    private val agent = AvatarData(id = "@assistant-olena:server", name = "Olena", size = AvatarSize.RoomListItem)

    @Test
    fun `a group is a rounded square, a person is round`() {
        assertRound(AvatarType.User, isRound = true)
        assertRound(AvatarType.Room(), isRound = false)
        assertRound(AvatarType.Room(isDm = true, heroes = persistentListOf(bob)), isRound = true)
        // Its heroes haven't come
        assertRound(AvatarType.Room(isDm = true), isRound = true)
        // A room of two that nobody marked as direct, and a direct one with more people
        assertRound(AvatarType.Room(heroes = persistentListOf(bob)), isRound = false)
        assertRound(AvatarType.Room(isDm = true, heroes = persistentListOf(bob, carol)), isRound = false)
        assertRound(AvatarType.Room(isDm = true, heroes = persistentListOf(bob), isTombstoned = true), isRound = false)
        // The same with a picture
        assertRound(AvatarType.Room(), isRound = false, url = "url")
        assertRound(AvatarType.Room(isDm = true, heroes = persistentListOf(bob)), isRound = true, url = "url")
    }

    @Test
    fun `a chat with an agent is the agent, a group with one is a group`() = runAndroidComposeUiTest<ComponentActivity> {
        val top = AgentAvatarPalette.gradient(agent.id, isLight = true).top
        show {
            Avatar(avatarData = room, avatarType = AvatarType.Room(isDm = true, heroes = persistentListOf(agent)))
        }
        assertThat(pixels()[26, 2].isLike(top)).isTrue()
    }

    @Test
    fun `an unnamed group is not its first member`() = runAndroidComposeUiTest<ComponentActivity> {
        val top = AgentAvatarPalette.gradient(agent.id, isLight = true).top
        show {
            Avatar(avatarData = room, avatarType = AvatarType.Room(heroes = persistentListOf(agent)))
        }
        assertThat(pixels()[26, 2].isLike(top)).isFalse()
    }

    @Test
    fun `an agent's own picture has the badge, where it is wanted`() {
        val fill = AgentAvatarPalette.gradient(agent.id, isLight = true).solid
        val picture = agent.copy(url = "url")
        val asRoom = AvatarType.Room(isDm = true, heroes = persistentListOf(picture))
        listOf(picture to AvatarType.User, room to asRoom).forEach { (data, type) ->
            listOf(true, false).forEach { showsAgentBadge ->
                runAndroidComposeUiTest<ComponentActivity> {
                    show {
                        Avatar(avatarData = data, avatarType = type, showsAgentBadge = showsAgentBadge)
                    }
                    // Beside the Peek, on the badge's disc
                    assertThat(pixels()[51, 44].isLike(fill)).isEqualTo(showsAgentBadge)
                }
            }
        }
    }

    private fun assertRound(type: AvatarType, isRound: Boolean, url: String? = null) = runAndroidComposeUiTest<ComponentActivity> {
        // Dark, as the plate of a room that moved is the colour of the light canvas
        show(darkTheme = true) {
            Avatar(avatarData = room.copy(url = url), avatarType = type)
        }
        // Outside of the circle, inside of the rounded square
        val corner = pixels()[5, 5]
        assertThat(corner == Color.Black).isEqualTo(isRound)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.pixels(): PixelMap {
        waitForIdle()
        return onNodeWithTag("avatar").captureToImage().toPixelMap()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.show(
        darkTheme: Boolean = false,
        content: @Composable () -> Unit,
    ) = setSafeContent {
        CompositionLocalProvider(LocalInspectionMode provides true) {
            ElementPreview(theme = if (darkTheme) Theme.Dark else Theme.Light, drawableFallbackForImages = CommonDrawables.sample_avatar) {
                Box(modifier = Modifier.size(60.dp).testTag("avatar")) { content() }
            }
        }
    }

    private fun Color.isLike(other: Color): Boolean =
        listOf(red to other.red, green to other.green, blue to other.blue).all { (a, b) -> abs(a - b) < 0.04f }
}
