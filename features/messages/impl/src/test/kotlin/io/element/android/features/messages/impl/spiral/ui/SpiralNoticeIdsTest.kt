/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.timeline.SpiralNotice
import org.junit.Test

/** A notice's ids are only checked for their first character by the parser: a crafted one must not become a UserId, which throws. */
class SpiralNoticeIdsTest {
    private val me = UserId("@anna:spiral.md")

    @Test
    fun `an id that isn't a user id opens no profile and names nobody`() {
        assertThat(SpiralNotice.ReferralJoined("@x", null).profileToOpen(me)).isNull()
        assertThat(SpiralNotice.IntroSuggestion("@x", "summary", "hi").profileToOpen(me)).isNull()
        val relayed = SpiralNotice.RelayedToOwner("note", "@x", "!room:spiral.md")
        assertThat(relayed.relayedSender()).isNull()
        assertThat(relayed.profileToOpen(me)).isNull()
    }

    @Test
    fun `a valid id opens its profile, but never my own`() {
        assertThat(SpiralNotice.ReferralJoined("@olena:spiral.md", null).profileToOpen(me)).isEqualTo(UserId("@olena:spiral.md"))
        assertThat(SpiralNotice.RelayedToOwner("note", me.value, "!room:spiral.md").profileToOpen(me)).isNull()
    }
}
