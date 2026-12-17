/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import androidx.annotation.StringRes
import io.element.android.libraries.spiral.strings.SpiralStrings

/** The three pages of an agent's settings (W5 § 4.3). */
enum class AgentSettingsSection {
    /** «Talking to people». */
    People,

    /** The persona. */
    Character,

    /** The assistant's voice language. */
    Calls,
}

/** The page's title, and the agent page's row that opens it. */
@StringRes
internal fun AgentSettingsSection.title(): Int = when (this) {
    AgentSettingsSection.People -> SpiralStrings.screen_agent_settings_people_title
    AgentSettingsSection.Character -> SpiralStrings.screen_agent_edit_persona_section
    AgentSettingsSection.Calls -> SpiralStrings.screen_agent_settings_calls_title
}
