/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.about

import androidx.annotation.StringRes
import io.element.android.features.preferences.impl.BuildConfig
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/** Where a row of About goes: a page outside the app, or a mail. */
sealed interface LegalTarget {
    data class Page(val url: String) : LegalTarget

    data class Mail(val address: String) : LegalTarget
}

/** One row of About (W10 § 8.7, iOS `LegalInformationScreen`). */
data class SpiralLegal(@StringRes val title: Int, val target: LegalTarget)

/** The app's source and the server's (AGPL-3.0 § 13); not live until the publication pushes the repository (publication.md). */
private const val SOURCE_CODE_URL = "https://github.com/spiral-group/android"
private const val SOURCES_LIST_URL = "$SOURCE_CODE_URL/blob/spiral/main/SOURCES.md"

/** The server's source is the one iOS's SOURCES.md names (publication.md: Android's points there). */
private const val SERVER_SOURCE_CODE_URL = "https://github.com/spiral-group/ios/blob/spiral/main/SOURCES.md#the-server"
private const val SOURCE_REQUEST_ADDRESS = "support@spiral.md"

/** Copyright, Terms of Use, Privacy Policy; the open-source licences come between these and [SpiralLegals.sources]. */
object SpiralLegals {
    val legal = listOf(
        SpiralLegal(CommonStrings.common_copyright, LegalTarget.Page(BuildConfig.URL_COPYRIGHT)),
        SpiralLegal(SpiralStrings.common_terms_of_use_spiral, LegalTarget.Page(BuildConfig.URL_ACCEPTABLE_USE)),
        SpiralLegal(CommonStrings.common_privacy_policy, LegalTarget.Page(BuildConfig.URL_PRIVACY)),
    )

    val sources = listOf(
        SpiralLegal(SpiralStrings.screen_legal_information_source_code_spiral, LegalTarget.Page(SOURCE_CODE_URL)),
        SpiralLegal(SpiralStrings.screen_legal_information_server_source_code_spiral, LegalTarget.Page(SERVER_SOURCE_CODE_URL)),
        SpiralLegal(SpiralStrings.screen_legal_information_all_sources_spiral, LegalTarget.Page(SOURCES_LIST_URL)),
        SpiralLegal(SpiralStrings.screen_legal_information_source_request_spiral, LegalTarget.Mail(SOURCE_REQUEST_ADDRESS)),
    )
}
