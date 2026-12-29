/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

private const val CODE = "Zk3aB_-9xKq0LmN1oPq2RsT3uVw4XyZ5aBc6DeF7gHi"
private const val NONCE = "Q2xtKImuvMg2MXo6288fS38BAfc7oakLkkhzTCCv2g8"

class PhoneLinkReturnTest {
    private val links = SpiralLinks("spiral.md")

    @Test
    fun `a confirmed number comes back with its code and whose link it was`() {
        for (url in listOf(
            "https://spiral.md/phone/linked#code=$CODE&nonce=$NONCE",
            "https://spiral.md/phone/linked#nonce=$NONCE&code=$CODE&new=1",
            "HTTPS://SPIRAL.md/phone/linked?x=1#code=$CODE&nonce=$NONCE",
        )) {
            assertWithMessage(url).that(links.phoneLinkReturn(url)).isEqualTo(PhoneLinkReturn.Confirmed(CODE, NONCE))
        }
        assertThat(links.phoneLinkReturn("https://spiral.md/phone/linked#code=$CODE")).isEqualTo(PhoneLinkReturn.Confirmed(CODE, null))
        assertThat(links.phoneLinkReturn("https://spiral.md/phone/linked#code=$CODE&nonce=short")).isEqualTo(PhoneLinkReturn.Confirmed(CODE, null))
    }

    @Test
    fun `cancelled, and what this build doesn't know, leaves nothing to finish`() {
        for (tail in listOf(
            "#result=cancelled&nonce=$NONCE",
            "",
            "#",
            "#code=",
            "#code=%zz",
            "#code=a%20b",
            "#result=moved",
            "?code=$CODE&nonce=$NONCE",
            // Not the server's shape: a forged one mustn't cost one of the account's ten tries
            "#code=${CODE.drop(1)}&nonce=$NONCE",
            "#code=${CODE}a&nonce=$NONCE",
        )) {
            assertWithMessage(tail).that(links.phoneLinkReturn("https://spiral.md/phone/linked$tail")).isInstanceOf(PhoneLinkReturn.Nothing::class.java)
        }
        // Whose page was left, which the app closes by it
        assertThat(links.phoneLinkReturn("https://spiral.md/phone/linked#result=cancelled&nonce=$NONCE")).isEqualTo(PhoneLinkReturn.Nothing(NONCE))
    }

    @Test
    fun `only that page of our host is a way back, and no app's own scheme`() {
        for (url in listOf(
            "spiral://phone-linked?result=linked&nonce=$NONCE",
            "spiral:///phone/linked#code=$CODE&nonce=$NONCE",
            "http://spiral.md/phone/linked#code=$CODE&nonce=$NONCE",
            "https://other.spiral.md/phone/linked#code=$CODE&nonce=$NONCE",
            "https://spiral.md@evil.example/phone/linked#code=$CODE&nonce=$NONCE",
            "https://spiral.md/phone/linked/x#code=$CODE&nonce=$NONCE",
            "https://spiral.md/@alice#code=$CODE&nonce=$NONCE",
        )) {
            assertWithMessage(url).that(links.phoneLinkReturn(url)).isNull()
        }
    }

    @Test
    fun `neither the code nor the nonce is in what a log would say`() {
        val text = PhoneLinkReturn.Confirmed(CODE, NONCE).toString() + PhoneLinkReturn.Nothing(NONCE)
        assertThat(text).doesNotContain(CODE)
        assertThat(text).doesNotContain(NONCE)
    }
}
