/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.dateformatter.api.spiral

import android.text.format.DateFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.util.GregorianCalendar
import java.util.Locale

/** On a device, where `java.time` is the copy built into the app: the computer's has the cases by itself. */
@RunWith(AndroidJUnit4::class)
class MonthCaseOnDeviceTest {
    private val day = LocalDateTime.of(2026, 12, 26, 14, 5)
    private val december = GregorianCalendar(2026, 11, 26).time

    private fun written(skeleton: String, language: String): String {
        val locale = Locale.forLanguageTag(language)
        return MonthCase.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(day)
    }

    @Test
    fun aDayAndItsMonth() {
        assertThat(written("dMMMM", "uk")).isEqualTo("26 грудня")
        assertThat(written("dMMMM", "ru")).isEqualTo("26 декабря")
        assertThat(written("dMMMM", "pl")).isEqualTo("26 grudnia")
        assertThat(written("dMMMM", "cs")).isEqualTo("26. prosince")
        assertThat(written("dMMMM", "en")).isEqualTo("December 26")
        assertThat(written("dMMMM", "de")).isEqualTo("26. Dezember")
        assertThat(written("dMMM", "uk")).isEqualTo("26 груд.")
    }

    @Test
    fun theLanguagesOwnLongDate() {
        assertThat(MonthCase.ofLocalized(FormatStyle.LONG, time = null, Locale.forLanguageTag("uk")).format(day).replace('\u202f', ' '))
            .isEqualTo("26 грудня 2026 р.")
    }

    /**
     * Every language of the phone: a date is what `java.time` makes of it but for the form of its month, and none is refused that wasn't
     * before (Toki Pona's patterns are, by both; no phone offers it).
     */
    @Test
    fun nothingElseOfADateChanges() {
        val skeletons = listOf("dMMMM", "dMMMMy", "EEEEdMMMM", "dMMM", "dMMMHHmm", "ddMMyy")
        val styles = listOf(FormatStyle.MEDIUM to null, FormatStyle.MEDIUM to FormatStyle.SHORT, FormatStyle.LONG to null)
        val changed = buildList {
            for (locale in Locale.getAvailableLocales()) {
                val patterns = skeletons.map { DateFormat.getBestDateTimePattern(locale, it) } +
                    styles.map { (date, time) -> DateTimeFormatterBuilder.getLocalizedDateTimePattern(date, time, IsoChronology.INSTANCE, locale) }
                for (pattern in patterns) {
                    val before = runCatching { DateTimeFormatter.ofPattern(pattern, locale).format(day) }.getOrNull()
                    val ours = runCatching { MonthCase.ofPattern(pattern, locale).format(day) }.getOrNull()
                    if (ours == before) continue
                    val letters = if ("MMMM" in pattern) "MMMM" else "MMM"
                    val inDate = SimpleDateFormat(letters, locale).format(december)
                    val alone = SimpleDateFormat(letters.replace('M', 'L'), locale).format(december)
                    if (ours?.replace(inDate, "#") != before?.replace(alone, "#")) add("$locale $pattern: $before -> $ours")
                }
            }
        }
        assertThat(changed).isEmpty()
    }
}
