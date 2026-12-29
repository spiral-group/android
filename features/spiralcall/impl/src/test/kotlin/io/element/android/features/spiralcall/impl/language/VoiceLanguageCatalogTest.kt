/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralVoiceLanguages
import io.element.android.libraries.preferences.test.FakePreferenceDataStoreFactory
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import kotlinx.coroutines.test.runTest
import org.junit.Test

private val UK = VoiceLanguage("uk", "Ukrainian")
private val EN = VoiceLanguage("en", "English")
private val PT_BR = VoiceLanguage("pt-BR", "Portuguese (Brazil)")

/** The voice catalog kept a day (W8 § 3.1): read once a day, Rust reads the body, and a failed or empty read keeps the last one. */
class VoiceLanguageCatalogTest {
    private val clock = FakeSystemClock(epochMillisResult = 1_000_000)
    private val reads = mutableListOf<String>()
    private var answer: Result<String> = Result.success("first")

    /** Rust's reading of each body the test sends. */
    private val bodies = mapOf("first" to listOf(UK, EN), "second" to listOf(PT_BR), "empty" to emptyList<VoiceLanguage>())

    private val catalog = DataStoreVoiceLanguageCatalog(
        preferenceDataStoreFactory = FakePreferenceDataStoreFactory(),
        reader = { sessionId -> answer.also { reads += sessionId.value } },
        rules = FakeSpiralVoiceLanguages(parseCatalogLambda = { bodies[it] }),
        systemClock = clock,
    )

    @Test
    fun `with nothing kept the catalog is read, Rust's languages are kept, and used`() = runTest {
        assertThat(catalog.kept()).isNull()
        assertThat(catalog.load(A_SESSION_ID)).isEqualTo(CatalogLoad(listOf(UK, EN), isReadFailed = false))
        assertThat(catalog.kept()).containsExactly(UK, EN).inOrder()
        assertThat(reads).containsExactly(A_SESSION_ID.value)
    }

    @Test
    fun `a catalog younger than a day is used without a read, and a day old one is read again`() = runTest {
        catalog.load(A_SESSION_ID)
        answer = Result.success("second")
        clock.epochMillisResult += VOICE_CATALOG_LIFETIME_MS - 1
        assertThat(catalog.load(A_SESSION_ID).languages).containsExactly(UK, EN).inOrder()
        assertThat(reads).hasSize(1)

        clock.epochMillisResult += 1
        assertThat(catalog.load(A_SESSION_ID).languages).containsExactly(PT_BR)
        assertThat(catalog.kept()).containsExactly(PT_BR)
        assertThat(reads).hasSize(2)
    }

    @Test
    fun `a failed read is no empty catalog, the kept one stays, however old, and the failure is said`() = runTest {
        catalog.load(A_SESSION_ID)
        clock.epochMillisResult += 10 * VOICE_CATALOG_LIFETIME_MS
        answer = Result.failure(AN_EXCEPTION)
        assertThat(catalog.load(A_SESSION_ID)).isEqualTo(CatalogLoad(listOf(UK, EN), isReadFailed = true))
        assertThat(catalog.kept()).containsExactly(UK, EN).inOrder()
    }

    @Test
    fun `a failed read with nothing kept gives no catalog, and says so`() = runTest {
        answer = Result.failure(AN_EXCEPTION)
        assertThat(catalog.load(A_SESSION_ID)).isEqualTo(CatalogLoad(null, isReadFailed = true))
        assertThat(catalog.kept()).isNull()
    }

    @Test
    fun `a body Rust doesn't read as a catalog is a failed read`() = runTest {
        answer = Result.success("<html>")
        assertThat(catalog.load(A_SESSION_ID)).isEqualTo(CatalogLoad(null, isReadFailed = true))
    }

    @Test
    fun `an empty catalog keeps the one there is, and isn't kept itself`() = runTest {
        catalog.load(A_SESSION_ID)
        clock.epochMillisResult += VOICE_CATALOG_LIFETIME_MS
        answer = Result.success("empty")
        assertThat(catalog.load(A_SESSION_ID)).isEqualTo(CatalogLoad(listOf(UK, EN), isReadFailed = false))
        assertThat(catalog.kept()).containsExactly(UK, EN).inOrder()
    }

    @Test
    fun `a clock set back before the read makes the catalog stale, not fresh for ever`() = runTest {
        catalog.load(A_SESSION_ID)
        clock.epochMillisResult -= 1
        answer = Result.success("second")
        assertThat(catalog.load(A_SESSION_ID).languages).containsExactly(PT_BR)
    }
}
