/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl.lookup

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.preferences.api.store.SpiralSessionDataStores
import io.element.android.libraries.preferences.api.store.SpiralSessionFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStoreContactsWordsTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `each account is told for itself`() = runTest {
        val files = HashMap<Pair<SessionId, SpiralSessionFile>, DataStore<Preferences>>()
        val stores = object : SpiralSessionDataStores {
            override fun get(sessionId: SessionId, file: SpiralSessionFile, sessionScope: CoroutineScope) = files.getOrPut(sessionId to file) {
                PreferenceDataStoreFactory.create(scope = backgroundScope) { folder.newFolder().resolve("words.preferences_pb") }
            }
        }
        fun wordsOf(sessionId: SessionId) = DataStoreContactsWords(stores, FakeMatrixClient(sessionId = sessionId), backgroundScope)
        assertThat(wordsOf(A_SESSION_ID).wereAccepted.first()).isFalse()
        wordsOf(A_SESSION_ID).accept()
        assertThat(wordsOf(A_SESSION_ID).wereAccepted.first()).isTrue()
        assertThat(wordsOf(A_SESSION_ID_2).wereAccepted.first()).isFalse()
    }
}
