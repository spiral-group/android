/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.phone

import androidx.annotation.StringRes
import io.element.android.features.spiralaccount.api.phoneLinkEndText
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralcontacts.api.PhoneLinkEnd
import io.element.android.libraries.ui.strings.CommonStrings

/** What went wrong with a number. How a confirmed one didn't reach the account has the words of [phoneLinkEndText]. */
@StringRes
internal fun phoneNumberProblemText(problem: PhoneNumberProblem): Int = when (problem) {
    PhoneNumberProblem.OtherAccount -> phoneLinkEndText(PhoneLinkEnd.OtherAccount)
    PhoneNumberProblem.LinkExpired -> phoneLinkEndText(PhoneLinkEnd.Expired)
    PhoneNumberProblem.Taken -> phoneLinkEndText(PhoneLinkEnd.Taken)
    PhoneNumberProblem.TooManyTries -> phoneLinkEndText(PhoneLinkEnd.TooManyTries)
    PhoneNumberProblem.NotFinished -> phoneLinkEndText(PhoneLinkEnd.NotSent)
    PhoneNumberProblem.Failed -> phoneLinkEndText(PhoneLinkEnd.Failed)
    PhoneNumberProblem.NotSaved -> SpiralStrings.screen_phone_number_save_failed
    PhoneNumberProblem.PageNotOpened -> CommonStrings.error_unknown
}
