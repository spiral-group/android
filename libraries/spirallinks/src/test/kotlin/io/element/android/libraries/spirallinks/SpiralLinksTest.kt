/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SpiralLinksTest {
    private val links = SpiralLinks("spiral.md")

    @Test
    fun `the parts have the lengths of the server`() {
        fun parses(path: String) = links.parse("https://spiral.md/$path") != null
        for (prefix in listOf("@", "c/", "!", "!room/$")) {
            assertThat(parses(prefix + "a".repeat(255))).isTrue()
            assertThat(parses(prefix + "a".repeat(256))).isFalse()
        }
        assertThat(parses("join/" + "a".repeat(3))).isFalse()
        assertThat(parses("join/" + "a".repeat(4))).isTrue()
        assertThat(parses("join/" + "a".repeat(64))).isTrue()
        assertThat(parses("join/" + "a".repeat(65))).isFalse()
        assertThat(parses("catalog/" + "a".repeat(64))).isTrue()
        assertThat(parses("catalog/" + "a".repeat(65))).isFalse()
        assertThat(parses("catalog/" + "a-".repeat(5_000))).isFalse()
    }

    @Test
    fun `only a room ID of 43 characters has no server`() {
        for (length in listOf(42, 44)) {
            val localpart = "a".repeat(length)
            assertThat(links.parse("spiral:///!$localpart")).isEqualTo(SpiralRoute.Room("!$localpart:spiral.md"))
        }
        val localpart = "a".repeat(43)
        assertThat(links.parse("spiral:///!$localpart")).isEqualTo(SpiralRoute.Room("!$localpart"))
    }

    @Test
    fun `a URL of our host is our own whether or not it is a link`() {
        for (url in listOf(
            "https://spiral.md",
            "https://spiral.md/@UPPER",
            "https://SPIRAL.md:8443/join/abc",
            "https://spiral.md:/",
            "https://spiral%2Emd/@alice",
            "https://someone@spiral.md/@alice",
        )) {
            assertThat(links.ownUri(url)).isEqualTo(OwnUri.Web)
        }
        for (url in listOf("spiral://phrase-changed?result=changed", "SPIRAL:whatever")) {
            assertThat(links.ownUri(url)).isEqualTo(OwnUri.Scheme)
        }
        for (url in listOf(
            "http://spiral.md/@alice",
            "https://staging.spiral.md/@alice",
            "https://spiral.md@evil.example/@alice",
            "https://evil.example\\@spiral.md/@alice",
            "https://spiral.md.evil.example/",
            "https://spiral.md./@alice",
            "https://spiral.md:evil/@alice",
            "https://spiral.md:80:90/@alice",
            "https://spiral.md%2F@evil.example/@alice",
            "https://spiral%252Emd/@alice",
            "https://spiral.md%zz/@alice",
            "https://spiral.md%00/@alice",
            " https://spiral.md/@alice",
            "https://matrix.to/#/@alice:spiral.md",
            "spiral.md/@alice",
            "",
        )) {
            assertThat(links.ownUri(url)).isEqualTo(OwnUri.None)
            assertThat(links.parse(url)).isNull()
        }
    }

    @Test
    fun `a broken escape is refused but the URL stays our own`() {
        for (path in listOf("@alice%", "@alice%4", "@alice%zz", "@a%zz", "@%FF", "%+1", "c/50%off")) {
            assertThat(links.parse("https://spiral.md/$path")).isNull()
            assertThat(links.ownUri("https://spiral.md/$path")).isEqualTo(OwnUri.Web)
            assertThat(links.parse("spiral:///$path")).isNull()
            assertThat(links.ownUri("spiral:///$path")).isEqualTo(OwnUri.Scheme)
        }
        // Only the path is read.
        assertThat(links.parse("https://spiral.md/@alice?q=%zz")).isEqualTo(SpiralRoute.User("@alice:spiral.md"))
        // Decoded once.
        assertThat(links.parse("https://spiral.md/%2540alice")).isNull()
    }

    @Test
    fun `an invitation is written for a valid token only`() {
        assertThat(links.webUrl(links.inviteRoute("Qz8Hf72Kd91")!!)).isEqualTo("https://spiral.md/join/Qz8Hf72Kd91")
        assertThat(links.schemeUrl(links.inviteRoute("Qz8Hf72Kd91")!!)).isEqualTo("spiral://join/Qz8Hf72Kd91")
        assertThat(links.inviteRoute("abc")).isNull()
        assertThat(links.webUrl(SpiralRoute.Invite("a/b/c"))).isNull()
    }

    @Test
    fun `another server's route has no link`() {
        assertThat(links.webUrl(SpiralRoute.User("@alice:matrix.org"))).isNull()
        assertThat(links.schemeUrl(SpiralRoute.Event("!abc:matrix.org", "\$event"))).isNull()
        assertThat(links.webUrl(SpiralRoute.FeedPost("1-1-1-1-1"))).isNull()
    }

    @Test
    fun `an invitation's token is never printed`() {
        val route = links.parse("https://spiral.md/join/Qz8Hf72Kd91")
        assertThat(route.toString()).isEqualTo("Invite(<redacted>)")
        assertThat("$route ${PendingInvite("Qz8Hf72Kd91")}").doesNotContain("Qz8Hf72Kd91")
    }

    @Test
    fun `only matrix to and the matrix scheme are wire links`() {
        assertThat(isMatrixWireLink("https://matrix.to/#/@alice:spiral.md")).isTrue()
        assertThat(isMatrixWireLink("https://matrix.to/#/!room:spiral.md/\$event?via=spiral.md")).isTrue()
        assertThat(isMatrixWireLink("matrix:u/alice:spiral.md")).isTrue()
        assertThat(isMatrixWireLink("https://evil.example/#/user/@a:spiral.md")).isFalse()
        assertThat(isMatrixWireLink("https://app.element.io/#/room/!abc:matrix.org")).isFalse()
        assertThat(isMatrixWireLink("https://matrix.to.evil.example/#/@alice:spiral.md")).isFalse()
        assertThat(isMatrixWireLink("element://user/@alice:spiral.md")).isFalse()
        assertThat(isMatrixWireLink("http://matrix.to/#/@alice:spiral.md")).isFalse()
    }

    @Test
    fun `the App Clip link is only a build's whose server has the Clip, and only for a token of the grammar`() {
        val route = SpiralRoute.Invite("Qz8Hf72Kd91")
        assertThat(SpiralLinks("staging.spiral.md").appClipUrl(route)).isNull()
        val prod = SpiralLinks("spiral.md", appClipBundleId = "com.veruslogistics.messenger.Clip")
        assertThat(prod.appClipUrl(route)).isEqualTo("https://appclip.apple.com/id?p=com.veruslogistics.messenger.Clip&invite=Qz8Hf72Kd91")
        assertThat(prod.appClipUrl(SpiralRoute.Invite("../x?y"))).isNull()
    }
}
