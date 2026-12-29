/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import com.google.i18n.phonenumbers.PhoneNumberUtil
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.api.PhoneNumberNormalizer
import java.util.Locale

/**
 * Google's libphonenumber, the library identity-login's `libphonenumber-js` is a port of: parse with the default region, keep only a
 * number valid for its region, format it as E.164. Its numbering data is as current as its release, not as old as the phone's system
 * (whose copy, behind `PhoneNumberUtils`, refuses e.g. Benin's ten-digit mobile numbers on Android 16).
 */
@ContributesBinding(AppScope::class)
class AndroidPhoneNumberNormalizer : PhoneNumberNormalizer {
    private val util by lazy { PhoneNumberUtil.getInstance() }

    override fun toE164(raw: String, defaultRegion: String?): E164? = runCatchingExceptions {
        val number = util.parse(raw, defaultRegion?.uppercase(Locale.ROOT))
        if (util.isValidNumber(number)) util.format(number, PhoneNumberUtil.PhoneNumberFormat.E164) else null
    }.getOrNull()?.let(::E164)
}
