/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.api

import androidx.annotation.StringRes
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralcontacts.api.PhoneLinkEnd
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The one place of the words that say why a confirmed number isn't on the account, for the number's page and for whoever never opened it.
 * - [PhoneLinkEnd.Taken] is the identity page's own approved text, in every language.
 * - [PhoneLinkEnd.OtherAccount] and [PhoneLinkEnd.Expired] are approved in English and Ukrainian (operator, 2026-12-22); the other languages come
 *   with iOS's. All three stand in `$android_only` of `tools/spiral/strings/overrides.json` until they come with iOS's strings.
 */
@StringRes
fun phoneLinkEndText(end: PhoneLinkEnd): Int = when (end) {
    PhoneLinkEnd.OtherAccount -> SpiralStrings.screen_phone_number_link_other_account
    PhoneLinkEnd.Expired -> SpiralStrings.screen_phone_number_link_expired
    PhoneLinkEnd.Taken -> SpiralStrings.screen_phone_number_taken
    PhoneLinkEnd.TooManyTries -> SpiralStrings.screen_feed_composer_error_rate_limited_later
    PhoneLinkEnd.NotSent -> CommonStrings.error_network_or_server_issue
    PhoneLinkEnd.Failed -> CommonStrings.error_unknown
}
