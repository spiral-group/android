/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.test.FakePreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DataStoreListeningLanguagesTest {
    @Test
    fun `a chat's language is one account's on this phone, is forgotten when off, and goes with the account`() = runTest {
        val languages = DataStoreListeningLanguages(FakePreferenceDataStoreFactory())
        assertThat(languages.read(ME, CHAT)).isEqualTo(Result.success(null))
        languages.keep(ME, CHAT, "uk")
        languages.keep(ME, OTHER_CHAT, "pl")
        languages.keep(OTHER, CHAT, "de")
        assertThat(languages.read(ME, CHAT)).isEqualTo(Result.success("uk"))
        assertThat(languages.follow(ME, OTHER_CHAT).first()).isEqualTo("pl")
        languages.keep(ME, CHAT, null)
        assertThat(languages.read(ME, CHAT)).isEqualTo(Result.success(null))
        assertThat(languages.read(ME, OTHER_CHAT)).isEqualTo(Result.success("pl"))

        languages.onSessionRemoved(ME.value)
        assertThat(languages.read(ME, OTHER_CHAT)).isEqualTo(Result.success(null))
        assertThat(languages.read(OTHER, CHAT)).isEqualTo(Result.success("de"))
    }

    private companion object {
        val ME = SessionId("@me:spiral.test")

        // Its id begins as the other's
        val OTHER = SessionId("@me:spiral.test2")
        val CHAT = RoomId("!a:spiral.test")
        val OTHER_CHAT = RoomId("!b:spiral.test")
    }
}
