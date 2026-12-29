/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.preferences.test.FakePreferenceDataStoreFactory
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MyLanguageStoreTest {
    @Test
    fun `a pick is kept, and «as on the phone» clears the language and stays a pick`() = runTest {
        val store = DataStoreMyLanguageStore(FakePreferenceDataStoreFactory())
        assertThat(store.read()).isEqualTo(PickedLanguage(null, isPicked = false))
        store.keep(PickedLanguage("pt-BR", isPicked = true))
        assertThat(store.read()).isEqualTo(PickedLanguage("pt-BR", isPicked = true))
        store.keep(PickedLanguage(null, isPicked = true))
        assertThat(store.read()).isEqualTo(PickedLanguage(null, isPicked = true))
    }
}
