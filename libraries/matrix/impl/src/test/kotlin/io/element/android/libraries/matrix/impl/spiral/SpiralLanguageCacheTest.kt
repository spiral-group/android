/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralLanguageCacheTest {
    private var locales = "en-US"
    private var reads = 0
    private val cache = SpiralLanguageCache(locales = { locales }, read = {
        reads++
        locales.substringBefore('-')
    })

    @Test
    fun `the language is read once for its locales, however many rows ask`() {
        repeat(50) { assertThat(cache.current()).isEqualTo("en") }
        assertThat(reads).isEqualTo(1)
    }

    @Test
    fun `new locales read the language again, and a recheck tells the switch once`() = runTest {
        assertThat(cache.current()).isEqualTo("en")
        val told = async { cache.changes.first() }
        runCurrent()
        locales = "uk-UA"
        cache.recheck()
        runCurrent()
        assertThat(told.await()).isEqualTo("uk")
        assertThat(cache.current()).isEqualTo("uk")
        assertThat(reads).isEqualTo(2)
    }

    @Test
    fun `a configuration change that keeps the language tells nothing`() = runTest {
        cache.current()
        val told = mutableListOf<String>()
        val listening = backgroundScope.async { cache.changes.collect { told += it } }
        runCurrent()
        locales = "en-GB"
        cache.recheck()
        runCurrent()
        assertThat(told).isEmpty()
        listening.cancel()
    }
}
