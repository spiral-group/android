/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.registration

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID_2
import io.element.android.libraries.preferences.test.FakePreferenceDataStoreFactory
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DataStoreSpiralPushDeviceStoreTest {
    @Test
    fun `the state is kept, updated and reset`() = runTest {
        val store = DataStoreSpiralPushDeviceStore(FakePreferenceDataStoreFactory().create("spiral_push_test"))
        assertThat(store.state()).isEqualTo(SpiralPushDeviceRecord())
        store.update { it.copy(pushKey = "K1", onServer = setOf("K0", "K1"), registered = "K1") }
        assertThat(store.state()).isEqualTo(SpiralPushDeviceRecord("K1", setOf("K0", "K1"), "K1"))
        store.update { it.copy(pushKey = null, onServer = it.onServer - "K0", registered = null) }
        assertThat(store.state()).isEqualTo(SpiralPushDeviceRecord(null, setOf("K1")))
        store.reset()
        assertThat(store.state()).isEqualTo(SpiralPushDeviceRecord())
    }

    @Test
    fun `one store per session, the same each time`() {
        val factory = DefaultSpiralPushDeviceStoreFactory(FakePreferenceDataStoreFactory())
        assertThat(factory.getOrCreate(A_SESSION_ID)).isSameInstanceAs(factory.getOrCreate(A_SESSION_ID))
        assertThat(factory.getOrCreate(A_SESSION_ID)).isNotSameInstanceAs(factory.getOrCreate(A_SESSION_ID_2))
    }
}
