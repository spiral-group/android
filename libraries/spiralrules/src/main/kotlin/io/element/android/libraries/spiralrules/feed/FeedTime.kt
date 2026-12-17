/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.feed

/**
 * How long ago something was posted, in the one unit shown. The words are the caller's: an ICU relative formatter with a numeric direction.
 */
data class FeedTime(val count: Int, val unit: FeedTimeUnit) {
    companion object {
        private const val MINUTE = 60L
        private const val HOUR = 60 * MINUTE
        private const val DAY = 24 * HOUR
        private const val MAX_AGE = Int.MAX_VALUE * DAY
        private const val DAYS_IN_WEEK = 7
        private const val DAYS_IN_MONTH = 30
        private const val DAYS_IN_YEAR = 365

        /**
         * Up to a day as iOS shows it, halves rounded up; from a day on floored, where iOS depends on the calendar (W12 § 11.1).
         *
         * @param ageSeconds now minus the post's time. A post of this very second or ahead of the phone's clock is a second old: never the
         * future, never zero.
         */
        fun ofAge(ageSeconds: Long): FeedTime {
            val age = ageSeconds.coerceIn(1, MAX_AGE)
            val minutes = roundedTo(MINUTE, age)
            val hours = roundedTo(HOUR, age)
            return when {
                age < MINUTE -> FeedTime(age.toInt(), FeedTimeUnit.Second)
                minutes < 60 -> FeedTime(minutes.toInt(), FeedTimeUnit.Minute)
                hours < 24 -> FeedTime(hours.toInt(), FeedTimeUnit.Hour)
                else -> ofDays((age / DAY).toInt().coerceAtLeast(1))
            }
        }

        private fun ofDays(days: Int) = when {
            days < DAYS_IN_WEEK -> FeedTime(days, FeedTimeUnit.Day)
            days < DAYS_IN_MONTH -> FeedTime(days / DAYS_IN_WEEK, FeedTimeUnit.Week)
            days < DAYS_IN_YEAR -> FeedTime(days / DAYS_IN_MONTH, FeedTimeUnit.Month)
            else -> FeedTime(days / DAYS_IN_YEAR, FeedTimeUnit.Year)
        }

        private fun roundedTo(unit: Long, seconds: Long) = (seconds + unit / 2) / unit
    }
}

enum class FeedTimeUnit {
    Second,
    Minute,
    Hour,
    Day,
    Week,
    Month,
    Year,
}
