/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/** A colour of an agent, from top to bottom. The white Peek reads at least 3:1 on either stop. */
@Immutable
data class AgentAvatarGradient(
    val top: Color,
    val bottom: Color,
) {
    /** The gradient as one fill, for a mark too small to show it. */
    val solid: Color = Color(
        red = (top.red + bottom.red) / 2,
        green = (top.green + bottom.green) / 2,
        blue = (top.blue + bottom.blue) / 2,
    )
}

/**
 * The eight system hues of the agents without a picture (question 390), an exception to the one monogram of people and rooms. Copied
 * from AgentAvatarPalette.swift of iOS: they are literals there too, until agent-brand-assets has them.
 */
object AgentAvatarPalette {
    private const val FNV_OFFSET = 2_166_136_261u
    private const val FNV_PRIME = 16_777_619u

    /** Coral, Amber, Green, Teal, Sky, Indigo, Violet, Rose. */
    internal val light = listOf(
        AgentAvatarGradient(top = Color(0xFFBF6F6F), bottom = Color(0xFFA54F38)), // raw: as on iOS
        AgentAvatarGradient(top = Color(0xFFB57951), bottom = Color(0xFF945F0E)), // raw: as on iOS
        AgentAvatarGradient(top = Color(0xFF6D9664), bottom = Color(0xFF327D53)), // raw: as on iOS
        AgentAvatarGradient(top = Color(0xFF4F988D), bottom = Color(0xFF017B7F)), // raw: as on iOS
        AgentAvatarGradient(top = Color(0xFF4294B6), bottom = Color(0xFF2771A6)), // raw: as on iOS
        AgentAvatarGradient(top = Color(0xFF16488E), bottom = Color(0xFF1F1D7A)), // raw: as on iOS
        AgentAvatarGradient(top = Color(0xFF8E7DBB), bottom = Color(0xFF81589A)), // raw: as on iOS
        AgentAvatarGradient(top = Color(0xFFB37194), bottom = Color(0xFF9F4E66)), // raw: as on iOS
    )
    internal val dark = listOf(
        AgentAvatarGradient(top = Color(0xFFA2595A), bottom = Color(0xFF7D331F)), // raw: as on iOS
        AgentAvatarGradient(top = Color(0xFF99633E), bottom = Color(0xFF6C4300)), // raw: as on iOS
        AgentAvatarGradient(top = Color(0xFF587D50), bottom = Color(0xFF165B38)), // raw: as on iOS
        AgentAvatarGradient(top = Color(0xFF377E77), bottom = Color(0xFF05565C)), // raw: as on iOS
        AgentAvatarGradient(top = Color(0xFF2E7B9A), bottom = Color(0xFF09517F)), // raw: as on iOS
        AgentAvatarGradient(top = Color(0xFF134182), bottom = Color(0xFF151062)), // raw: as on iOS
        AgentAvatarGradient(top = Color(0xFF76679F), bottom = Color(0xFF5F3B74)), // raw: as on iOS
        AgentAvatarGradient(top = Color(0xFFA55E85), bottom = Color(0xFF86334E)), // raw: as on iOS
    )

    /** The colour of the agent of [agentId]: from the whole id alone, so the same on every screen and device. */
    fun gradient(agentId: String, isLight: Boolean): AgentAvatarGradient {
        val gradients = if (isLight) light else dark
        return gradients[stableIndex(agentId, gradients.size)]
    }

    /** FNV-1a over the UTF-8, reduced by its high bits: agents of one server share a long suffix. */
    internal fun stableIndex(agentId: String, count: Int): Int {
        val hash = agentId.encodeToByteArray().fold(FNV_OFFSET) { hash, byte -> (hash xor byte.toUByte().toUInt()) * FNV_PRIME }
        return (hash.toULong() * count.toULong() shr 32).toInt()
    }
}
