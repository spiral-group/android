/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import java.util.Locale
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class FeedTimeWordsTest : RobolectricTest() {
    private val now = PREVIEW_NOW

    @Test
    fun `the card's time reads as iOS's, in English and in Ukrainian`() {
        val english = resources(Locale.ENGLISH)
        assertThat(FeedTimeWords.shown(english, now - 5.minutes, now, Locale.ENGLISH)).isEqualTo("5 min ago")
        assertThat(FeedTimeWords.shown(english, now - 2.hours, now, Locale.ENGLISH)).isEqualTo("2 hr ago")
        assertThat(FeedTimeWords.shown(english, now - 1.days, now, Locale.ENGLISH)).isEqualTo("1 day ago")
        assertThat(FeedTimeWords.shown(english, now - 3.days, now, Locale.ENGLISH)).isEqualTo("3 days ago")
        val ukrainian = Locale.forLanguageTag("uk")
        assertThat(FeedTimeWords.shown(resources(ukrainian), now - 34.minutes, now, ukrainian)).isEqualTo("34 хв тому")
    }

    private fun resources(locale: Locale): Resources {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = Configuration(context.resources.configuration).apply { setLocale(locale) }
        return context.createConfigurationContext(configuration).resources
    }

    @Test
    fun `a screen reader hears whole words`() {
        assertThat(FeedTimeWords.spoken(now - 5.minutes, now, Locale.ENGLISH)).isEqualTo("5 minutes ago")
    }
}
