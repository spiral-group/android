/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.deeplink.impl

import android.content.Intent
import androidx.core.net.toUri
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/**
 * Security baseline F5: MainActivity is exported, so any app can send a notification's link. Every id in it is checked; a link with
 * one that isn't an id is dropped as a whole, in every build (upstream built them unchecked, and a debug build crashed).
 */
class DeeplinkIdsTest : RobolectricTest() {
    @Test
    fun `a link whose ids aren't ids is dropped`() {
        val sut = DefaultDeeplinkParser()
        listOf(
            "elementx://open/alice",
            "elementx://open/%40alice",
            "elementx://open/@alice:server.org/not-a-room",
            "elementx://open/@alice:server.org/%23alias:server.org",
            "elementx://open/@alice:server.org/!aRoomId:domain/not-a-thread",
            "elementx://open/@alice:server.org/!aRoomId:domain//not-an-event",
            "elementx://open/@alice:server.org/!aRoomId:domain/\$aThreadId/not-an-event",
            "elementx://spiral/alice/post/p1",
            "elementx://spiral/%20/notices",
        ).forEach { link ->
            assertWithMessage(link).that(sut.getFromIntent(Intent(Intent.ACTION_VIEW, link.toUri()))).isNull()
        }
    }
}
