/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.api

/**
 * A phone number in E.164. One phone has one spelling, so it is made by [PhoneNumberNormalizer] from what a person wrote, or read back
 * from where such a one was kept; whether it is one the platform takes is Rust's to say (`SpiralPhoneLookupRules.isE164`).
 *
 * Never logged: [toString] shows no digit.
 */
@JvmInline
value class E164(val value: String) {
    override fun toString(): String = "E164(…)"
}
