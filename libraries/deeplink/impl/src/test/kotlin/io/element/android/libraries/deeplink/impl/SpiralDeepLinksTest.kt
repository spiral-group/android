/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.deeplink.impl

import android.content.Intent
import androidx.core.net.toUri
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.deeplink.api.DeeplinkData
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** A direct notification's link, made and read back (A13 § 8). */
class SpiralDeepLinksTest : RobolectricTest() {
    private val alice = SessionId("@alice:spiral.md")
    private val parser = DefaultDeeplinkParser()
    private val creator = DefaultSpiralDeepLinkCreator()

    private fun parse(uri: String) = parser.getFromIntent(Intent(Intent.ACTION_VIEW, uri.toUri()))

    @Test
    fun `every target is read back as it was made, ids with any character`() {
        val targets = listOf(
            SpiralTarget.Approval("a1"),
            SpiralTarget.Verification("v/1 ?#"),
            SpiralTarget.Post("p1"),
            SpiralTarget.Notices,
            SpiralTarget.Activity,
            null,
        )
        for (target in targets) {
            val link = creator.create(alice, target)
            assertThat(link).startsWith("elementx://spiral/%40alice%3Aspiral.md")
            assertThat(parse(link)).isEqualTo(DeeplinkData.Spiral(alice, target))
        }
    }

    @Test
    fun `a missing, blank or unknown part opens the app as it was in that session`() {
        assertThat(parse("elementx://spiral/%40alice%3Aspiral.md/approval")).isEqualTo(DeeplinkData.Spiral(alice, null))
        assertThat(parse("elementx://spiral/%40alice%3Aspiral.md/approval/")).isEqualTo(DeeplinkData.Spiral(alice, null))
        assertThat(parse("elementx://spiral/%40alice%3Aspiral.md/a-newer-screen/x")).isEqualTo(DeeplinkData.Spiral(alice, null))
    }

    @Test
    fun `without a session nothing is opened, and a malformed one doesn't throw`() {
        assertThat(parse("elementx://spiral")).isNull()
        assertThat(parse("elementx://spiral/")).isNull()
        assertThat(parse("elementx://spiral/not-an-mxid/post/p1")).isNull()
    }

    @Test
    fun `upstream's links are read as before`() {
        assertThat(parse("elementx://open/@alice:spiral.md")).isEqualTo(DeeplinkData.Root(alice))
    }

    @Test
    fun `its text names the kind only, never the account or an id`() {
        val targets = listOf(SpiralTarget.Approval("a1"), SpiralTarget.Post("p1"), SpiralTarget.Notices, null)
        val texts = targets.map { DeeplinkData.Spiral(alice, it).toString() }
        assertThat(texts).containsExactly("Spiral(Approval)", "Spiral(Post)", "Spiral(Notices)", "Spiral(app)").inOrder()
    }
}
