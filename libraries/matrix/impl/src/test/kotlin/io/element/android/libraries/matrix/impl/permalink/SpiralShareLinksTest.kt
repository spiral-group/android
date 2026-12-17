/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.permalink

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spirallinks.SpiralLinks
import org.junit.Assert.assertThrows
import org.junit.Test

/** W2 § 8 and § 13.4: what copying or sharing a room or a message gives. */
class SpiralShareLinksTest {
    private val links = SpiralLinks("spiral.md")

    @Test
    fun `a room is shared by its alias on our server, else by its id`() {
        assertThat(links.roomLink("!PGBmctdJNFwoAOHtvM:spiral.md", "#general:spiral.md")).isEqualTo("https://spiral.md/c/general")
        assertThat(links.roomLink("!PGBmctdJNFwoAOHtvM:spiral.md", null)).isEqualTo("https://spiral.md/!PGBmctdJNFwoAOHtvM")
        assertThat(links.roomLink("!PGBmctdJNFwoAOHtvM:spiral.md", "#room:matrix.org")).isEqualTo("https://spiral.md/!PGBmctdJNFwoAOHtvM")
        assertThat(links.roomLink("!abc:matrix.org", "#general:spiral.md")).isEqualTo("https://spiral.md/c/general")
        assertThat(links.roomLink("!AAqRfsRDGVHZXJXcRsLGXNtVGVzdDEyMzQ1Njc4OTAx", null))
            .isEqualTo("https://spiral.md/!AAqRfsRDGVHZXJXcRsLGXNtVGVzdDEyMzQ1Njc4OTAx")
    }

    @Test
    fun `another server's room has no link`() {
        assertThrows(NoSpiralLinkException::class.java) { links.roomLink("!abc:matrix.org", null) }
    }

    @Test
    fun `a message is shared by the room's id`() {
        val event = "\$WUzJ-abZT4jooldYohZlI8ueLnHGrng5De38aiOg31M"
        assertThat(links.eventLink("!PGBmctdJNFwoAOHtvM:spiral.md", event)).isEqualTo("https://spiral.md/!PGBmctdJNFwoAOHtvM/$event")
    }

    @Test
    fun `a message of another server, or an old event id, has no link`() {
        val event = "\$WUzJ-abZT4jooldYohZlI8ueLnHGrng5De38aiOg31M"
        assertThrows(NoSpiralLinkException::class.java) { links.eventLink("!abc:matrix.org", event) }
        assertThrows(NoSpiralLinkException::class.java) { links.eventLink("!PGBmctdJNFwoAOHtvM:spiral.md", "\$old:server") }
    }
}
