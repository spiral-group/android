/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.tokens.spiral.generated.spiralColorsDark
import io.element.android.compound.tokens.spiral.generated.spiralColorsLight
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import org.junit.Test

/** The vectors of iOS's AgentAvatarPaletteTests and AgentAvatarTests, and the sizes of the badge and the dot. */
class SpiralAvatarTest {
    @Test
    fun `the colour comes from the whole id alone, and never changes`() {
        val agents = listOf(
            "@assistant-alex:spiral.example",
            "@assistant-mira:spiral.example",
            "@agent-research:spiral.example",
            "@agent-notes:spiral.example",
            "@assistant-sam:spiral.example",
            "@agent-support:spiral.example",
        )
        assertThat(agents.map { AgentAvatarPalette.stableIndex(it, 8) }).containsExactly(7, 6, 4, 6, 3, 1).inOrder()
        // The server is part of the id
        assertThat(listOf("@assistant-alex:example.org", "@assistant-alex:matrix.example").map { AgentAvatarPalette.stableIndex(it, 6) })
            .containsExactly(4, 2)
            .inOrder()
        assertThat(AgentAvatarPalette.gradient(agents[0], isLight = true)).isEqualTo(AgentAvatarPalette.light.last())
        assertThat(AgentAvatarPalette.gradient(agents[0], isLight = false)).isEqualTo(AgentAvatarPalette.dark.last())
    }

    @Test
    fun `every agent of one server can have every colour`() {
        val indices = (0 until 200).map { AgentAvatarPalette.stableIndex("@assistant-person-$it:spiral.example", 8) }
        assertThat(indices.toSet()).isEqualTo((0..7).toSet())
        assertThat(AgentAvatarPalette.light).hasSize(8)
        assertThat(AgentAvatarPalette.dark).hasSize(8)
    }

    @Test
    fun `the white Peek reads 3 to 1 on every colour`() {
        (AgentAvatarPalette.light + AgentAvatarPalette.dark).forEach { gradient ->
            listOf(gradient.top, gradient.bottom, gradient.solid).forEach { assertThat(whiteContrast(it)).isAtLeast(3.0) }
        }
        val gradient = AgentAvatarGradient(top = Color(0xFF204060), bottom = Color(0xFF406080))
        assertThat(gradient.solid).isEqualTo(Color(0xFF305070))
    }

    @Test
    fun `the white letter reads on the monogram, 4,5 to 1 where it is small`() {
        listOf(spiralColorsLight, spiralColorsDark).forEach { colors ->
            listOf(colors.avatarMonogramTop, colors.avatarMonogramBottom).forEach { assertThat(whiteContrast(it)).isAtLeast(3.0) }
            listOf(colors.avatarMonogramSmallTop, colors.avatarMonogramSmallBottom).forEach { assertThat(whiteContrast(it)).isAtLeast(4.5) }
        }
    }

    @Test
    fun `people and rooms keep the monogram`() {
        listOf("@lena:spiral.example", "!agent-research:spiral.example", "#assistant-alex:spiral.example", "agent-x").forEach {
            assertThat(it.isAgentId()).isFalse()
        }
        listOf("@agent-x:spiral.example", "@assistant-x:other.example").forEach { assertThat(it.isAgentId()).isTrue() }
    }

    @Test
    fun `the badge scales with the avatar, within its limits`() {
        assertThat(listOf(24, 32, 52, 96, 120).map { agentBadgeSize(it.dp) }).containsExactly(13.dp, 13.dp, 18.dp, 24.dp, 24.dp).inOrder()
    }

    @Test
    fun `every avatar has one of the six sizes`() {
        // Not avatars of Spiral: the bar's is drawn at its own, and the others are of screens it doesn't have
        val others = setOf(AvatarSize.OtherAccountItem, AvatarSize.ActiveCallItem)
        (AvatarSize.entries - others).forEach { size ->
            assertThat(size.dp).isIn(listOf(16.dp, 24.dp, 32.dp, 52.dp, 96.dp, 120.dp))
        }
    }

    private fun whiteContrast(color: Color): Double = 1.05 / (color.luminance() + 0.05)
}
