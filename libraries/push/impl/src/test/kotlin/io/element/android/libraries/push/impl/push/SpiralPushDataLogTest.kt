/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.push

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.pushproviders.api.PushData
import org.junit.Test

/** Security baseline N3: a push's client secret, which maps pushes to an account, never reaches a log through its data's text. */
class SpiralPushDataLogTest {
    @Test
    fun `a push's text names its event and room, never its client secret`() {
        val text = PushData(eventId = AN_EVENT_ID, roomId = A_ROOM_ID, unread = 2, clientSecret = "cs-never-logged").toString()
        assertThat(text).doesNotContain("cs-never-logged")
        assertThat(text).contains(AN_EVENT_ID.value)
        assertThat(text).contains(A_ROOM_ID.value)
    }
}
