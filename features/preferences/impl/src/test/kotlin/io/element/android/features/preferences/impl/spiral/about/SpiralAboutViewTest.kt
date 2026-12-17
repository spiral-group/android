/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.preferences.impl.spiral.about

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.preferences.impl.BuildConfig
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** A16-4: About is Spiral's legal list, the licences, the sources and the source request (W10 § 8.7), not Element's. */
class SpiralAboutViewTest : RobolectricTest() {
    @Test
    fun `each row opens its page or the mail, and nothing of Element's is there`() = runAndroidComposeUiTest<ComponentActivity> {
        val opened = mutableListOf<LegalTarget>()
        var licences = 0
        setContent { SpiralAboutView(onLegalClick = { opened += it }, onOpenSourceLicensesClick = { licences++ }, onBackClick = {}) }
        fun tap(title: Int) = onNodeWithText(activity!!.getString(title)).performScrollTo().performClick()
        tap(SpiralStrings.common_terms_of_use_spiral)
        tap(CommonStrings.common_privacy_policy)
        tap(CommonStrings.common_open_source_licenses)
        tap(SpiralStrings.screen_legal_information_source_request_spiral)
        assertThat(opened).containsExactly(
            LegalTarget.Page(BuildConfig.URL_ACCEPTABLE_USE),
            LegalTarget.Page(BuildConfig.URL_PRIVACY),
            LegalTarget.Mail("support@spiral.md"),
        ).inOrder()
        assertThat(licences).isEqualTo(1)
        onNodeWithText("support@spiral.md").assertExists()
        onNodeWithText(activity!!.getString(CommonStrings.common_acceptable_use_policy)).assertDoesNotExist()
        assertThat(SpiralLegals.legal.map { it.target } + SpiralLegals.sources.map { it.target })
            .containsNoneOf(LegalTarget.Page("https://element.io/copyright"), LegalTarget.Page("https://element.io/privacy"))
    }
}
