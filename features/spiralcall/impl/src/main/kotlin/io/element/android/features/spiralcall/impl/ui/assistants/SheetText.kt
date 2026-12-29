/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.element.android.features.spiralcall.impl.language.languageName
import io.element.android.features.spiralcall.impl.ui.LanguageLabel
import io.element.android.features.spiralcall.impl.ui.joined
import io.element.android.libraries.dateformatter.api.spiral.MonthCase
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import java.time.Instant
import java.time.ZoneId

/** A text of the assistants' sheet and pill: which words, which the view puts into the app's language. */
@Immutable
sealed interface SheetText {
    /** A name as it is. */
    data class Plain(val text: String) : SheetText

    data class Res(@StringRes val id: Int, val args: ImmutableList<Arg>) : SheetText

    /** «2 assistants». */
    data class Assistants(val count: Int) : SheetText

    /** One after another, the language's separator between them. */
    data class Joined(val parts: ImmutableList<SheetText>) : SheetText

    @Immutable
    sealed interface Arg {
        data class Text(val text: SheetText) : Arg

        data class Count(val count: Int) : Arg

        /** Inside a sentence, a comma between them. */
        data class Languages(val languages: ImmutableList<LanguageLabel>) : Arg

        /** «Mira, Taras and Oksana». */
        data class People(val names: ImmutableList<String>) : Arg

        data class Time(val atEpochMs: Long, val zone: ZoneId) : Arg

        data class Date(val atEpochMs: Long, val zone: ZoneId) : Arg
    }

    companion object {
        fun of(@StringRes id: Int): SheetText = Res(id, persistentListOf())

        fun of(@StringRes id: Int, vararg args: Arg): SheetText = Res(id, persistentListOf(*args))

        fun of(@StringRes id: Int, name: String): SheetText = Res(id, persistentListOf(Arg.Text(Plain(name))))

        fun of(@StringRes id: Int, languages: List<LanguageLabel>): SheetText = Res(id, persistentListOf(Arg.Languages(languages.toImmutableList())))

        /** «Your assistant, in the call». */
        val yourAssistantIsIn = of(
            SpiralStrings.a11y_native_call_agent_pill_in_call,
            Arg.Text(of(SpiralStrings.screen_native_call_agent_pill_your_assistant)),
        )
        val yourAssistantLeft = of(SpiralStrings.screen_native_call_assistants_error_left)

        fun joined(vararg parts: SheetText?): SheetText = Joined(parts.filterNotNull().toImmutableList())
    }
}

@Composable
internal fun SheetText.words(): String = when (this) {
    is SheetText.Plain -> text
    is SheetText.Assistants -> pluralStringResource(SpiralPlurals.screen_native_call_assistants_count, count, count)
    is SheetText.Joined -> parts.map { it.words() }.joinToString(stringResource(SpiralStrings.common_call_length_separator))
    is SheetText.Res -> {
        val values = args.map { it.value() }.toTypedArray()
        stringResource(id, *values)
    }
}

@Composable
private fun SheetText.Arg.value(): Any {
    val locale = LocalConfiguration.current.locales[0]
    return when (this) {
        is SheetText.Arg.Text -> text.words()
        is SheetText.Arg.Count -> count
        is SheetText.Arg.Languages -> languages.joinToString(", ") { languageName(it.code, locale, it.catalogName) }
        is SheetText.Arg.People -> joined(names, locale)
        is SheetText.Arg.Time -> DateFormat.getTimeFormat(LocalContext.current).run {
            timeZone = java.util.TimeZone.getTimeZone(zone)
            format(java.util.Date(atEpochMs))
        }
        is SheetText.Arg.Date -> MonthCase.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMMM"), locale)
            .format(Instant.ofEpochMilli(atEpochMs).atZone(zone))
    }
}
