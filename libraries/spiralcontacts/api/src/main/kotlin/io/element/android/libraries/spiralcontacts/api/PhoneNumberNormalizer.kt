/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.api

/** Makes the one E.164 of a number written in a phone book (API.md «The hash»). */
fun interface PhoneNumberNormalizer {
    /**
     * @param raw the number as the phone book holds it, in any national or international form.
     * @param defaultRegion ISO 3166 alpha-2 for a number written without a country code, as Rust's round names it; `null` lets only
     * international forms through.
     * @return its E.164, or `null` when it is not a valid number: such a contact is not sent.
     */
    fun toE164(raw: String, defaultRegion: String?): E164?
}
