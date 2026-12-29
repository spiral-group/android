/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.androidutils.text

import android.telephony.TelephonyManager
import android.text.SpannableString
import android.text.Spanned
import android.text.style.URLSpan
import android.text.util.Linkify
import androidx.core.text.getSpans
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow.newInstanceOf

/** The vectors are iPhone's too; the two fixed texts are the backend's (`crisis.rs`). */
class HelpLinesTest : RobolectricTest() {
    @Test
    fun `the fixed answers link both numbers and the directory`() {
        listOf(ENGLISH, UKRAINIAN, "Jestem AI. Ukraina 0 800 21 01 60, USA 988, inne kraje findahelpline.com.").forEach { text ->
            assertThat(links(text)).containsExactly(
                "0 800 21 01 60" to "tel:0800210160",
                "988" to "tel:988",
                "findahelpline.com" to "http://findahelpline.com",
            ).inOrder()
        }
    }

    @Test
    fun `the Ukrainian line is a link in any region and without the rest of the text`() {
        // Norway's numbers have 8 digits, the detector's own idea of a number differs by the region
        listOf("NO", "US", "DE", "UA").forEach { region ->
            shadowOf(newInstanceOf(TelephonyManager::class.java)).setSimCountryIso(region)
            listOf(
                "0 800 21 01 60",
                "0800210160",
                "0-800-21-01-60",
                "0\u00A0800\u00A021\u00A001\u00A060",
                "0 800 210 160",
                "0\u202F800\u202F21\u202F01\u202F60",
                "0\u2011800\u2011210\u2011160",
            ).forEach { number ->
                assertThat(links("Телефонуйте $number.")).containsExactly(number to "tel:0800210160")
            }
        }
    }

    @Test
    fun `988 is a number of its own only beside a help line`() {
        assertThat(links("The flat costs 988 a month.")).isEmpty()
        assertThat(links("988 or findahelpline.com").map { it.second }).containsExactly("tel:988", "http://findahelpline.com").inOrder()
        assertThat(links("0 800 21 01 60 or 988").map { it.second }).containsExactly("tel:0800210160", "tel:988").inOrder()
    }

    @Test
    fun `digits of something longer aren't a help line`() {
        listOf("1988", "988-123", "9881", "+988", "12.988", "988,5", "1,988", "https://spiral.md/988").forEach { other ->
            assertThat(links("$other findahelpline.com").map { it.second }).doesNotContain("tel:988")
        }
        listOf("0 800 21 01 601", "10 800 21 01 60", "+0 800 21 01 60").forEach { other ->
            assertThat(links(other).map { it.second }).doesNotContain("tel:0800210160")
        }
    }

    @Test
    fun `the detector's longer number doesn't swallow the line`() {
        listOf("UA", "PL", "GB", "DE", "US").forEach { region ->
            shadowOf(newInstanceOf(TelephonyManager::class.java)).setSimCountryIso(region)
            listOf("US 988 24/7, findahelpline.com", "US 988 – 24/7, findahelpline.com").forEach { text ->
                assertThat(links(text).filter { it.second.startsWith("tel:") }).containsExactly("988" to "tel:988")
            }
            assertThat(links("Україна 0 800 21 01 60 – 24/7")).containsExactly("0 800 21 01 60" to "tel:0800210160")
        }
    }

    @Test
    fun `an international number that holds the digits stays whole`() {
        shadowOf(newInstanceOf(TelephonyManager::class.java)).setSimCountryIso("UA")
        assertThat(links("findahelpline.com, +380 98 988 12 34").map { it.second }).contains("tel:+380989881234")
        assertThat(links("findahelpline.com (+380 98 988 12 34)").map { it.second }).doesNotContain("tel:988")
    }

    @Test
    fun `a group of somebody's number isn't the line, and the number stays whole`() {
        shadowOf(newInstanceOf(TelephonyManager::class.java)).setSimCountryIso("UA")
        assertThat(links("findahelpline.com, or call me: 050 988 12 34").map { it.second }).contains("tel:0509881234")
        listOf("050 988 12 34", "050\u00A0988\u00A012\u00A034", "+380 98 988 12 34").forEach { number ->
            assertThat(links("$number findahelpline.com").map { it.second }).doesNotContain("tel:988")
            assertThat(linkHelpLinesInHtml("<li>$number</li>", "$number findahelpline.com")).isEqualTo("<li>$number</li>")
        }
        assertThat(links("24/7 988, findahelpline.com")).contains("988" to "tel:988")
    }

    @Test
    fun `brackets and quotes are no part of the number`() {
        listOf("Lifeline (988), findahelpline.com", "«988» findahelpline.com").forEach { text ->
            assertThat(links(text)).contains("988" to "tel:988")
        }
    }

    @Test
    fun `an assistant's list has the number as a link though the address is in another item`() {
        val body = "- US: 988\n- `988`\n- findahelpline.com"
        val html = "<ul><li>US: 988</li><li><code>988</code></li><li>findahelpline.com</li></ul>"
        assertThat(linkHelpLinesInHtml(html, body))
            .isEqualTo("""<ul><li>US: <a href="tel:988">988</a></li><li><code>988</code></li><li>findahelpline.com</li></ul>""")
        listOf("https://example.org/988", "example.org/988", "+380 98 988 12 34", "<pre><code>a\n988</code></pre>").forEach { other ->
            assertThat(linkHelpLinesInHtml("<p>$other</p>", "$other findahelpline.com")).isEqualTo("<p>$other</p>")
        }
        assertThat(linkHelpLinesInHtml("<ul><li>flat 988</li></ul>", "- flat 988")).isEqualTo("<ul><li>flat 988</li></ul>")
    }

    @Test
    fun `a link somebody set over the digits stays`() {
        val text = SpannableString(ENGLISH)
        val start = ENGLISH.indexOf("988")
        text.setSpan(URLSpan("https://988lifeline.org"), start, start + 3, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        assertThat(links(text)).contains("988" to "https://988lifeline.org")
        assertThat(links(text).map { it.second }).doesNotContain("tel:988")
    }

    @Test
    fun `where numbers aren't linked, neither are the help lines`() {
        assertThat(links(ENGLISH, Linkify.WEB_URLS).map { it.second }).containsExactly("http://findahelpline.com")
    }

    private fun links(text: CharSequence, mask: Int = Linkify.WEB_URLS or Linkify.PHONE_NUMBERS or Linkify.EMAIL_ADDRESSES): List<Pair<String, String>> {
        val linked = LinkifyHelper.linkify(SpannableString(text), mask) as Spanned
        return linked.getSpans<URLSpan>(0, linked.length)
            .sortedBy { linked.getSpanStart(it) }
            .map { linked.substring(linked.getSpanStart(it), linked.getSpanEnd(it)) to it.url }
    }

    private companion object {
        const val ENGLISH = "I'm an AI and can't help in a crisis, but people can, right now. If you are in danger, call your local emergency number. " +
            "Free help lines, day and night: Ukraine 0 800 21 01 60, the US 988 (call or text), other countries findahelpline.com. " +
            "If you can, tell someone near you how you feel."
        const val UKRAINIAN = "Я штучний інтелект і не можу допомогти в кризі, але люди можуть — просто зараз. Якщо ви в небезпеці, телефонуйте 112 " +
            "або на місцевий номер екстреної допомоги. Безкоштовні лінії підтримки, цілодобово: Україна 0 800 21 01 60, США 988 (дзвінок або " +
            "повідомлення), інші країни findahelpline.com. Якщо можете, розкажіть комусь поруч, що з вами."
    }
}
