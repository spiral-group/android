/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.permalink

import androidx.core.net.toUri
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomAlias
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** W2 § 13, Permalinks: what a link in a message is to the timeline. */
class SpiralPermalinkParserTest : RobolectricTest() {
    private val parser = SpiralPermalinkParser(SpiralLinks("spiral.md"), SpiralMatrixToConverter())

    @Test
    fun `a person's Spiral link is a user link`() {
        assertThat(parser.parse("https://spiral.md/@alice")).isEqualTo(PermalinkData.UserLink(UserId("@alice:spiral.md")))
        assertThat(parser.parse("spiral:///@alice")).isEqualTo(PermalinkData.UserLink(UserId("@alice:spiral.md")))
    }

    @Test
    fun `an alias link is a room link by alias`() {
        assertThat(parser.parse("https://spiral.md/c/general"))
            .isEqualTo(PermalinkData.RoomLink(RoomAlias("#general:spiral.md").toRoomIdOrAlias()))
    }

    @Test
    fun `a room link is a room link by id, also of a version 12 room`() {
        assertThat(parser.parse("https://spiral.md/!PGBmctdJNFwoAOHtvM"))
            .isEqualTo(PermalinkData.RoomLink(RoomId("!PGBmctdJNFwoAOHtvM:spiral.md").toRoomIdOrAlias()))
        assertThat(parser.parse("https://spiral.md/!AAqRfsRDGVHZXJXcRsLGXNtVGVzdDEyMzQ1Njc4OTAx"))
            .isEqualTo(PermalinkData.RoomLink(RoomId("!AAqRfsRDGVHZXJXcRsLGXNtVGVzdDEyMzQ1Njc4OTAx").toRoomIdOrAlias()))
    }

    @Test
    fun `a message link is a room link with its event and no via`() {
        val event = "\$WUzJ-abZT4jooldYohZlI8ueLnHGrng5De38aiOg31M"
        assertThat(parser.parse("https://spiral.md/!PGBmctdJNFwoAOHtvM/$event")).isEqualTo(
            PermalinkData.RoomLink(RoomId("!PGBmctdJNFwoAOHtvM:spiral.md").toRoomIdOrAlias(), eventId = EventId(event))
        )
    }

    @Test
    fun `an invitation, a template and a post are no room and no person`() {
        for (url in listOf("https://spiral.md/join/Qz8Hf72Kd91", "https://spiral.md/catalog/poll", "spiral:///feed/01933f2a-7c2e-7b44-9a51-3f1e2d4c5b01")) {
            assertThat(parser.parse(url)).isEqualTo(PermalinkData.FallbackLink(url.toUri()))
        }
    }

    @Test
    fun `a localpart the grammar takes but Matrix doesn't is no person`() {
        val url = "https://spiral.md/@" + "a".repeat(255)
        assertThat(parser.parse(url)).isEqualTo(PermalinkData.FallbackLink(url.toUri()))
    }

    @Test
    fun `our host's other pages and another environment are plain links`() {
        val urls = listOf(
            "https://spiral.md/@Alice",
            "https://spiral.md/brand/privacy",
            "https://other.spiral.md/@alice",
            "spiral://phrase-changed?result=changed",
        )
        for (url in urls) {
            assertThat(parser.parse(url)).isInstanceOf(PermalinkData.FallbackLink::class.java)
        }
    }

    // The SDK's parser behind matrix.to and matrix: has no JVM build, so only the path that stays in Kotlin is run here.
    @Test
    fun `a matrix to link still goes to upstream's parser`() {
        assertThat(parser.parse("https://matrix.to/#/@it/sme:matrix.org")).isEqualTo(PermalinkData.UserLink(UserId("@it/sme:matrix.org")))
    }

    @Test
    fun `Element web and any host's fragment are plain links`() {
        for (url in listOf("https://evil.example/#/user/@a:spiral.md", "https://app.element.io/#/room/!abc:matrix.org", "element://user/@alice:spiral.md")) {
            assertThat(parser.parse(url)).isEqualTo(PermalinkData.FallbackLink(url.toUri()))
        }
    }
}
