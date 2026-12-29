/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.test.FakePreferenceDataStoreFactory
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DataStorePickedAssistantsTest {
    @Test
    fun `a pick is one chat's of one account, and goes with the account`() = runTest {
        val picks = DataStorePickedAssistants(FakePreferenceDataStoreFactory())
        val chat = picks.of(ME, RoomId("!a:spiral.test"))
        val other = picks.of(OTHER, RoomId("!a:spiral.test"))
        assertThat(chat.read()).isNull()
        chat.keep("mine")
        other.keep("theirs")
        assertThat(picks.of(ME, RoomId("!a:spiral.test")).read()).isEqualTo("mine")
        assertThat(picks.of(ME, RoomId("!b:spiral.test")).read()).isNull()

        picks.onSessionRemoved(ME.value)
        assertThat(chat.read()).isNull()
        assertThat(other.read()).isEqualTo("theirs")
    }

    private companion object {
        val ME = SessionId("@me:spiral.test")

        // Its id begins as the other's
        val OTHER = SessionId("@me:spiral.test2")
    }
}
