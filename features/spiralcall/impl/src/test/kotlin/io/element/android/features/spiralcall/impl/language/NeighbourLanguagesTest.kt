/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralVoiceLanguages
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.libraries.preferences.test.FakePreferenceDataStoreFactory
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.IOException

/** The other's language of the interpreter: kept for the next call, and never one's own. */
class NeighbourLanguagesTest {
    private val languages = FakeCallLanguages()
    private val asks = mutableListOf<FakeSpiralVoiceLanguages.SuggestAsk>()
    private val rules = FakeSpiralVoiceLanguages(suggestedLambda = { ask ->
        asks += ask
        listOfNotNull(ask.selected, "de")
    })

    @Test
    fun `the last pick is one account's, kept for its next call, and gone with it`() = runTest {
        val words = DataStoreNeighbourLanguages(FakePreferenceDataStoreFactory())
        val neighbours = neighbours(words)
        val mine = neighbours.of(ME)
        assertThat(mine.read()).isNull()
        mine.keep("fr")
        mine.keep("pt-BR")
        assertThat(neighbours.of(ME).read()).isEqualTo("pt-BR")
        // The other account's first call asks
        assertThat(neighbours.of(OTHER).read()).isNull()
        neighbours.of(OTHER).keep("de")

        words.onSessionRemoved(ME.value)
        assertThat(neighbours.of(ME).read()).isNull()
        assertThat(neighbours.of(OTHER).read()).isEqualTo("de")
    }

    @Test
    fun `a device that can't read or keep it has none, and nothing breaks`() = runTest {
        val broken = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow { throw IOException("no disk") }

            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = throw IOException("no disk")
        }
        val words = DataStoreNeighbourLanguages(
            object : PreferenceDataStoreFactory {
                override fun create(name: String) = broken
            },
        )
        val neighbours = neighbours(words)
        assertThat(neighbours.of(ME).read()).isNull()
        neighbours.of(ME).keep("fr")
        words.onSessionRemoved(ME.value)
    }

    @Test
    fun `the page offers every language but mine, Rust's first ones first, the last pick ticked`() = runTest {
        val neighbours = neighbours()
        assertThat(neighbours.offer("fr").first()).isNull()
        languages.offer.value = aLanguageOffer(selected = "uk", phone = "en")
        val offer = checkNotNull(neighbours.offer("fr").first())
        assertThat(offer.languages.map { it.code }).containsExactly("en", "pl", "de", "fr", "qqx").inOrder()
        assertThat(offer.suggested).containsExactly("fr", "de").inOrder()
        assertThat(offer.selected).isEqualTo("fr")
        assertThat(offer.phone).isNull()
        assertThat(asks.single()).isEqualTo(
            FakeSpiralVoiceLanguages.SuggestAsk("fr", listOf("en-GB"), listOf("pl"), listOf("en", "pl", "de", "fr", "qqx"), SUGGESTED_LANGUAGES)
        )
        // Kept from when it wasn't mine
        assertThat(neighbours.offer("uk").first()?.selected).isNull()
    }

    private fun TestScope.neighbours(
        words: DataStoreNeighbourLanguages = DataStoreNeighbourLanguages(FakePreferenceDataStoreFactory()),
    ) = DefaultNeighbourLanguages(
        words,
        languages,
        object : DeviceLanguages {
            override val current = MutableStateFlow(PersonLanguages(app = "uk-UA", device = listOf("en-GB")))

            override fun keyboards() = listOf("pl")
        },
        rules,
        testCoroutineDispatchers(),
    )

    private companion object {
        val ME = SessionId("@me:spiral.test")

        // Its id begins as the other's
        val OTHER = SessionId("@me:spiral.test2")
    }
}
