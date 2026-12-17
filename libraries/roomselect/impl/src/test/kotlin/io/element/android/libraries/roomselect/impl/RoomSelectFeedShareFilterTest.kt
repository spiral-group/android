/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.roomselect.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.roomselect.api.RoomSelectFilter
import org.junit.Test

/** W12 § 6.10: a feed post is shared into Spiral chats only, never one a bridge's bot or puppet is in. */
class RoomSelectFeedShareFilterTest {
    @Test
    fun `a chat with a bridge's bot or puppet among its heroes isn't offered, any other is`() {
        fun info(vararg heroes: String) = aRoomInfo(heroes = heroes.map { MatrixUser(UserId(it)) })
        assertThat(RoomSelectFilter.FeedShare.accepts(info("@bob:spiral.md", "@carol:spiral.md"))).isTrue()
        assertThat(RoomSelectFilter.FeedShare.accepts(info())).isTrue()
        assertThat(RoomSelectFilter.FeedShare.accepts(info("@bob:spiral.md", "@telegram_12345:spiral.md"))).isFalse()
        assertThat(RoomSelectFilter.FeedShare.accepts(info("@whatsappbot:spiral.md"))).isFalse()
    }
}
