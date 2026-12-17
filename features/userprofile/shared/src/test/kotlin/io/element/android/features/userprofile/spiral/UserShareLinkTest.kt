/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.features.userprofile.shared.UserProfileNodeHelper
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spirallinks.SpiralLinks
import org.junit.Test

/** W2, § 8 and § 13.4: what Share on a profile hands over. */
class UserShareLinkTest {
    private val links = SpiralLinks("spiral.md")

    private fun shareLink(userId: String) = UserProfileNodeHelper(UserId(userId)).shareLink(links)

    @Test
    fun `a person of our server shares their Spiral link, not matrix to`() {
        assertThat(shareLink("@telegram_123456789:spiral.md")).isEqualTo("https://spiral.md/@telegram_123456789")
    }

    @Test
    fun `nobody else has a link to share`() {
        assertThat(shareLink("@alice:matrix.org")).isNull()
        assertThat(shareLink("@alice:other.spiral.md")).isNull()
    }
}
