/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.settings

import androidx.annotation.StringRes
import io.element.android.libraries.spiral.strings.SpiralStrings

/**
 * The tone as a choice (W5 § 4.3). On the wire it is free text: a preset is sent as its words in the app's language, and a tone is
 * recognised as one by those words, trimmed and in any case; anything else is «Your own».
 */
enum class TonePreset(@StringRes val words: Int) {
    Friendly(SpiralStrings.screen_agent_edit_tone_friendly),
    Business(SpiralStrings.screen_agent_edit_tone_business),
    Calm(SpiralStrings.screen_agent_edit_tone_calm),
    Brief(SpiralStrings.screen_agent_edit_tone_brief),
    ;

    companion object {
        /** [tone] as a preset, its words given by [wordsOf] in the app's language; `null` when it is none. */
        fun matching(tone: String, wordsOf: (TonePreset) -> String): TonePreset? {
            val trimmed = tone.trim()
            return entries.firstOrNull { wordsOf(it).trim().equals(trimmed, ignoreCase = true) }
        }
    }
}
