/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.link

import androidx.core.net.toUri
import com.google.common.truth.Expect
import io.element.android.libraries.matrix.api.core.RoomAlias
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.impl.permalink.SpiralMatrixToConverter
import io.element.android.libraries.matrix.impl.permalink.SpiralPermalinkParser
import io.element.android.libraries.matrix.test.permalink.FakePermalinkParser
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.wysiwyg.link.Link
import org.junit.Rule
import org.junit.Test

/** The cases of iOS's `AttributedStringBuilderTests` (phishing*, valid*), and Spiral's own links (W2 § 12, § 15 Q5). */
class SpiralLinkCheckerTest : RobolectricTest() {
    @get:Rule val expect: Expect = Expect.create()

    /** What the shared parser makes of the URLs below, as SpiralPermalinkParser does. */
    private val parser = FakePermalinkParser { url ->
        when (url) {
            "https://matrix.to/#/@alice:matrix.org" -> PermalinkData.UserLink(UserId("@alice:matrix.org"))
            "https://matrix.to/#/@bob:matrix.org" -> PermalinkData.UserLink(UserId("@bob:matrix.org"))
            "https://matrix.to/#/#room:matrix.org" -> PermalinkData.RoomLink(RoomAlias("#room:matrix.org").toRoomIdOrAlias())
            "https://matrix.to/#/#another-room:matrix.org" -> PermalinkData.RoomLink(RoomAlias("#another-room:matrix.org").toRoomIdOrAlias())
            "https://spiral.md/@thief" -> PermalinkData.UserLink(UserId("@thief:spiral.md"))
            "https://spiral.md/c/room" -> PermalinkData.RoomLink(RoomAlias("#room:spiral.md").toRoomIdOrAlias())
            else -> PermalinkData.FallbackLink(url.toUri())
        }
    }
    private val checker = SpiralLinkChecker(parser)

    private fun check(url: String, text: String, safe: Boolean) {
        expect.withMessage("[$text]($url)").that(checker.isSafe(Link(url, text))).isEqualTo(safe)
    }

    @Test
    fun `the cases of iOS`() {
        check("https://matrix.org", "https://element.io", safe = false)
        check("https://matrix.org", "link", safe = true)
        check("https://matrix.org", "‮https://matrix.org", safe = true)
        check("https://matrix.org", "@alice:matrix.org", safe = false)
        check("https://matrix.to/#/@alice:matrix.org", "@alice:matrix.org", safe = true)
        check("https://matrix.to/#/@bob:matrix.org", "@alice:matrix.org", safe = false)
        check("https://matrix.org", "👉️ @alice:matrix.org", safe = false)
        check("https://matrix.org", "👉️ https://element.io", safe = false)
        check("https://element.io", "👉️ https://element.io", safe = true)
        check("https://matrix.org", "https://element﹒io", safe = false)
        check("https://matrix.to/#/#offensive-room:matrix.org", "https://matrix.to/#/#beautiful-room:matrix.org", safe = false)
        check("https://matrix.to/#/#beautiful-room:matrix.org", "https://matrix.to/#/#beautiful-room:matrix.org", safe = true)
        check("https://matrix.org", "#room:matrix.org", safe = false)
        check("https://matrix.to/#/#room:matrix.org", "#room:matrix.org", safe = true)
        check("https://matrix.to/#/#another-room:matrix.org", "#room:matrix.org", safe = false)
        check("https://matrix.org", "👉️ #room:matrix.org", safe = false)
    }

    @Test
    fun `Spiral's own links are compared whole, not by their host`() {
        check("https://spiral.md/@thief", "https://spiral.md/@bank", safe = false)
        check("https://spiral.md/@thief", "https://spiral.md/@thief", safe = true)
        check("https://spiral.md/@thief", "@bank:spiral.md", safe = false)
        check("https://spiral.md/@thief", "@thief:spiral.md", safe = true)
        check("https://spiral.md/c/room", "#room:spiral.md", safe = true)
        check("https://spiral.md/c/room", "#other:spiral.md", safe = false)
        check("https://spiral.md/@thief", "spiral.md/@thief", safe = true)
        check("https://spiral.md/@thief", "Bank", safe = true)
    }

    @Test
    fun `a URL with a right-to-left override is refused, as upstream`() {
        check("https://example‮.org", "text", safe = false)
    }

    @Test
    fun `with the real Spiral parser, Spiral's links are read as the app reads them`() {
        val real = SpiralLinkChecker(SpiralPermalinkParser(SpiralLinks("spiral.md"), SpiralMatrixToConverter()))
        expect.that(real.isSafe(Link("https://spiral.md/@thief", "@thief:spiral.md"))).isTrue()
        expect.that(real.isSafe(Link("spiral:///@thief", "@thief:spiral.md"))).isTrue()
        expect.that(real.isSafe(Link("https://spiral.md/@thief", "@bank:spiral.md"))).isFalse()
        expect.that(real.isSafe(Link("https://spiral.md/c/room", "#room:spiral.md"))).isTrue()
        expect.that(real.isSafe(Link("https://spiral.md/c/other", "#room:spiral.md"))).isFalse()
        expect.that(real.isSafe(Link("https://evil.example/#/user/@thief:spiral.md", "@thief:spiral.md"))).isFalse()
        expect.that(real.isSafe(Link("https://spiral.md/@thief", "https://spiral.md/@bank"))).isFalse()
    }

    @Test
    fun `a link is found where iOS's NSDataDetector finds one, measured on macOS`() {
        // [text, the length iOS found, 0 for none]
        val cases = listOf(
            "mailto:a@b.org" to 14,
            "ftp://example.org" to 17,
            "spiral:///@alice" to 16,
            "spiral://join/T1234" to 19,
            "spiral:///c/general" to 19,
            "foo://bar" to 9,
            "x-app://open" to 12,
            "sms:123" to 7,
            "tel:+123456" to 11,
            "file:///etc/passwd" to 18,
            "matrix.org" to 10,
            "example.com" to 11,
            "example.io" to 10,
            "https://spiral.md/@bank" to 23,
            "HTTPS://SPIRAL.MD/@X" to 20,
            "https://1.2.3.4" to 15,
            "@alice:matrix.org" to 10,
            "#room:matrix.org" to 10,
            "note:something" to 0,
            "abc:def" to 0,
            "javascript:alert(1)" to 0,
            "data:text/html,hi" to 0,
            "spiral:@alice" to 0,
            "localhost:8008" to 0,
            "1.2.3.4" to 0,
        )
        for ((text, length) in cases) {
            expect.withMessage(text).that(linkLength(text)).isEqualTo(length)
        }
    }

    @Test
    fun `a link of iOS's kinds that Android didn't find is compared whole`() {
        check("https://spiral.md/@thief", "spiral:///@bank", safe = false)
        check("https://spiral.md/@thief", "tel:+123456", safe = false)
        check("https://example.org", "1.2.3.4", safe = true)
    }

    @Test
    fun `escapes decode as iOS's removingPercentEncoding does`() {
        expect.that("https://matrix.org/a%20b".percentDecoded()).isEqualTo("https://matrix.org/a b")
        expect.that("https://matrix.org/%zz".percentDecoded()).isEqualTo("https://matrix.org/%zz")
        expect.that("https://matrix.org/%".percentDecoded()).isEqualTo("https://matrix.org/%")
        expect.that("https://matrix.org/%C3%28".percentDecoded()).isNull()
        expect.that("https://matrix.org/%E2%82".percentDecoded()).isNull()
    }

    @Test
    fun `a URL whose escapes aren't UTF-8 is never the same as its text`() {
        check("https://matrix.org/%C3%28", "https://matrix.org/%C3%28", safe = false)
        check("https://matrix.org/a%20b", "https://matrix.org/a b", safe = true)
    }
}
