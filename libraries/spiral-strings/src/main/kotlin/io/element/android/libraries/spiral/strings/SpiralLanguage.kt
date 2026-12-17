/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.strings

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** The language Spiral's strings are read in, for the line of a post written in many (W9 § 4.9, § 6.7). */
object SpiralLanguage {
    /**
     * The app's language as a lowercase primary subtag (`uk`, `en`): English where Spiral's strings fall back to English. The tag's
     * primary subtag, as `Locale.language` is the legacy `in`, `iw`, `ji` on older Android, where a line is keyed `id`, `he`, `yi`.
     */
    fun of(context: Context): String {
        val configuration = context.resources.configuration
        val language = configuration.locales[0]?.toLanguageTag()?.substringBefore('-') ?: return "en"
        if (language == "en") return language
        val probe = SpiralStrings.notification_interactive_post_your_move
        val english = context.createConfigurationContext(Configuration(configuration).apply { setLocale(Locale.ENGLISH) }).getString(probe)
        return if (context.getString(probe) != english) language else "en"
    }
}
