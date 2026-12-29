/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Google's libphonenumber, with numbering data as current as its release (not the system's copy). */
@RunWith(RobolectricTestRunner::class)
class AndroidPhoneNumberNormalizerTest {
    private val normalizer = AndroidPhoneNumberNormalizer()

    @Test
    fun `the ways one number is written collapse to one E164`() {
        listOf("+380501234567", "+380 50 123 45 67", "+38 (050) 123-45-67", "050 123 45 67", "0501234567", "00380501234567")
            .forEach { assertThat(normalizer.toE164(it, "UA")?.value).isEqualTo("+380501234567") }
        // The region is read in any case
        assertThat(normalizer.toE164("050 123 45 67", "ua")?.value).isEqualTo("+380501234567")
    }

    @Test
    fun `a national number takes the given region`() {
        assertThat(normalizer.toE164("(650) 253-0000", "US")?.value).isEqualTo("+16502530000")
        assertThat(normalizer.toE164("030 901820", "DE")?.value).isEqualTo("+4930901820")
    }

    @Test
    fun `an international number ignores the region`() {
        assertThat(normalizer.toE164("+1 650-253-0000", "UA")?.value).isEqualTo("+16502530000")
        assertThat(normalizer.toE164("+380501234567", null)?.value).isEqualTo("+380501234567")
    }

    @Test
    fun `numbers from ranges newer than the system's data are read`() {
        // Benin's ten-digit mobile numbers (the leading 01, since 2024-11) and Belgium's 0450 mobile range: Android 16's own copy of the
        // numbering plan, the one PhoneNumberUtils reads, refuses both
        assertThat(normalizer.toE164("+229 01 95 12 34 56", "UA")?.value).isEqualTo("+2290195123456")
        assertThat(normalizer.toE164("0450 00 12 34", "BE")?.value).isEqualTo("+32450001234")
    }

    @Test
    fun `what is not a valid number is not sent`() {
        listOf("12", "", "  ", "not a number", "*100#", "+999 123 456 789").forEach { assertThat(normalizer.toE164(it, "UA")).isNull() }
        // A national number with no region to read it by
        assertThat(normalizer.toE164("0501234567", null)).isNull()
        // The calling code written apart from the rest is still one number
        assertThat(normalizer.toE164("+38 0 50 123 45 67", "UA")?.value).isEqualTo("+380501234567")
    }
}
