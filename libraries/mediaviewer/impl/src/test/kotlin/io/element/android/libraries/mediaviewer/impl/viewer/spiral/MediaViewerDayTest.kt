/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class MediaViewerDayTest {
    private val zone = ZoneId.of("Europe/Kyiv")
    private val now = LocalDateTime.of(2026, 11, 27, 16, 0).atZone(zone).toInstant().toEpochMilli()

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int) =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun format(sent: Long, locale: Locale, today: String, yesterday: String) = MediaViewerDay.format(
        sentMillis = sent,
        nowMillis = now,
        zone = zone,
        locale = locale,
        todayLabel = today,
        yesterdayLabel = yesterday,
        dayMonthPattern = "d MMMM",
        dayMonthYearPattern = "d MMMM y",
        timePattern = "HH:mm",
    )

    @Test
    fun `today, yesterday, this year and another year in English`() {
        val en = Locale.ENGLISH
        assertThat(format(at(2026, 11, 27, 14, 32), en, "Today", "Yesterday")).isEqualTo("Today, 14:32")
        assertThat(format(at(2026, 11, 26, 9, 5), en, "Today", "Yesterday")).isEqualTo("Yesterday, 09:05")
        assertThat(format(at(2026, 11, 3, 18, 40), en, "Today", "Yesterday")).isEqualTo("3 November, 18:40")
        assertThat(format(at(2025, 12, 31, 23, 59), en, "Today", "Yesterday")).isEqualTo("31 December 2025, 23:59")
    }

    @Test
    fun `the same in Ukrainian`() {
        val uk = Locale.forLanguageTag("uk")
        assertThat(format(at(2026, 11, 27, 0, 0), uk, "Сьогодні", "Учора")).isEqualTo("Сьогодні, 00:00")
        assertThat(format(at(2026, 11, 26, 23, 59), uk, "Сьогодні", "Учора")).isEqualTo("Учора, 23:59")
        assertThat(format(at(2026, 11, 3, 18, 40), uk, "Сьогодні", "Учора")).isEqualTo("3 листопада, 18:40")
        assertThat(format(at(2024, 2, 29, 8, 0), uk, "Сьогодні", "Учора")).isEqualTo("29 лютого 2024, 08:00")
    }

    @Test
    fun `the day is the device's, not UTC's`() {
        // 01:30 on the 27th in Kyiv is 23:30 on the 26th in UTC: still today here.
        assertThat(format(at(2026, 11, 27, 1, 30), Locale.ENGLISH, "Today", "Yesterday")).isEqualTo("Today, 01:30")
        val today = LocalDate.of(2026, 11, 27)
        assertThat(MediaViewerDay.kind(LocalDate.of(2026, 1, 1), today)).isEqualTo(MediaViewerDay.Kind.ThisYear)
        assertThat(MediaViewerDay.kind(LocalDate.of(2025, 11, 27), today)).isEqualTo(MediaViewerDay.Kind.OtherYear)
    }
}
