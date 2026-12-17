/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import io.element.android.libraries.mediaviewer.api.MediaInfo
import java.time.ZoneId

/** "Today, 14:32" for [mediaInfo], in the device's language, zone and clock; the formatted day when the time isn't known. */
@Composable
internal fun rememberViewerDay(mediaInfo: MediaInfo): String? {
    val sent = mediaInfo.sentTimeMillis
    if (sent == null || LocalInspectionMode.current) return mediaInfo.dateSent
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = DateFormat.is24HourFormat(context)
    return remember(sent, locale, is24Hour) {
        val now = System.currentTimeMillis()
        fun relative(at: Long) = DateUtils.getRelativeTimeSpanString(at, now, DateUtils.DAY_IN_MILLIS).toString()
            .replaceFirstChar { it.titlecase(locale) }
        MediaViewerDay.format(
            sentMillis = sent,
            nowMillis = now,
            zone = ZoneId.systemDefault(),
            locale = locale,
            todayLabel = relative(now),
            yesterdayLabel = relative(now - DateUtils.DAY_IN_MILLIS),
            dayMonthPattern = DateFormat.getBestDateTimePattern(locale, "dMMMM"),
            dayMonthYearPattern = DateFormat.getBestDateTimePattern(locale, "dMMMMy"),
            timePattern = DateFormat.getBestDateTimePattern(locale, if (is24Hour) "Hm" else "hm"),
        )
    }
}
