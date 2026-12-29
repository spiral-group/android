/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.preferences.api.store.SpiralSessionDataStores
import io.element.android.libraries.preferences.api.store.SpiralSessionFile
import io.element.android.libraries.spiralcontacts.api.OwnNumber
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumberState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStoreOwnPhoneNumberMemoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `the flags come back, the number doesn't, and no digit of it is in the file`() = runTest {
        val file = folder.newFolder().resolve("own.preferences_pb")
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { file }
        val stores = object : SpiralSessionDataStores {
            override fun get(sessionId: SessionId, file: SpiralSessionFile, sessionScope: CoroutineScope): DataStore<Preferences> = store
        }
        val memory = DataStoreOwnPhoneNumberMemory(stores, FakeMatrixClient(), backgroundScope)
        assertThat(memory.read()).isNull()
        memory.write(OwnPhoneNumberState.Known(hasNumber = true, mayLookUp = false, number = OwnNumber("+380 ••••••• 67", true, true)))
        assertThat(memory.read()).isEqualTo(OwnPhoneNumberState.Known(hasNumber = true, mayLookUp = false, number = null))
        assertThat(file.readText()).doesNotContain("380")
        memory.write(OwnPhoneNumberState.Unavailable)
        assertThat(memory.read()).isEqualTo(OwnPhoneNumberState.Unavailable)
        memory.write(OwnPhoneNumberState.Unknown)
        assertThat(memory.read()).isEqualTo(OwnPhoneNumberState.Unavailable)
    }
}
