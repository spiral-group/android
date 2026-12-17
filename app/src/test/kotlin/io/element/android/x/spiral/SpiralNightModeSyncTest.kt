/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import android.app.UiModeManager
import android.os.Build
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.theme.Theme
import io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The system is told the in-app theme, so the next cold start's splash is drawn in it (cold-start-research.md § 5 row 4). */
@OptIn(ExperimentalCoroutinesApi::class)
class SpiralNightModeSyncTest : RobolectricTest() {
    private val store = InMemoryAppPreferencesStore(theme = Theme.Dark.name)
    private val told = mutableListOf<Int>()

    private fun TestScope.aSync() = SpiralNightModeSync(backgroundScope, store, RuntimeEnvironment.getApplication(), testCoroutineDispatchers())

    @Test
    fun `each in-app theme is its night mode, Black dark too`() {
        assertThat(applicationNightMode(Theme.System)).isEqualTo(UiModeManager.MODE_NIGHT_AUTO)
        assertThat(applicationNightMode(Theme.Light)).isEqualTo(UiModeManager.MODE_NIGHT_NO)
        assertThat(applicationNightMode(Theme.Dark)).isEqualTo(UiModeManager.MODE_NIGHT_YES)
        assertThat(applicationNightMode(Theme.Black)).isEqualTo(UiModeManager.MODE_NIGHT_YES)
    }

    @Test
    fun `the stored theme is told at the start and again when it changes, not twice for the same`() = runTest {
        backgroundScope.launch { aSync().follow(lastTold = SpiralNightModeSync.NOT_TOLD) { told += it } }
        runCurrent()
        assertThat(told).containsExactly(UiModeManager.MODE_NIGHT_YES)
        // Black is dark for the system as well: nothing new to tell
        store.setTheme(Theme.Black.name)
        runCurrent()
        assertThat(told).containsExactly(UiModeManager.MODE_NIGHT_YES)
        store.setTheme(Theme.Light.name)
        runCurrent()
        store.setTheme(Theme.System.name)
        runCurrent()
        assertThat(told).containsExactly(UiModeManager.MODE_NIGHT_YES, UiModeManager.MODE_NIGHT_NO, UiModeManager.MODE_NIGHT_AUTO).inOrder()
    }

    @Test
    fun `the mode the system was told last is not told again at the start`() = runTest {
        backgroundScope.launch { aSync().follow(lastTold = UiModeManager.MODE_NIGHT_YES) { told += it } }
        runCurrent()
        assertThat(told).isEmpty()
        store.setTheme(Theme.Light.name)
        runCurrent()
        assertThat(told).containsExactly(UiModeManager.MODE_NIGHT_NO)
    }

    @Test
    fun `a system that refuses once is told again at the next change`() = runTest {
        var isRefusing = true
        backgroundScope.launch {
            aSync().follow(lastTold = SpiralNightModeSync.NOT_TOLD) {
                if (isRefusing) error("refused")
                told += it
            }
        }
        runCurrent()
        isRefusing = false
        store.setTheme(Theme.Light.name)
        runCurrent()
        store.setTheme(Theme.Dark.name)
        runCurrent()
        assertThat(told).containsExactly(UiModeManager.MODE_NIGHT_NO, UiModeManager.MODE_NIGHT_YES).inOrder()
    }

    @Test
    fun `it starts once per process, and the next process doesn't tell what the system was told`() = runTest {
        val sync = aSync()
        sync.start { told += it }
        sync.start { told += it }
        runCurrent()
        store.setTheme(Theme.Light.name)
        runCurrent()
        assertThat(told).containsExactly(UiModeManager.MODE_NIGHT_YES, UiModeManager.MODE_NIGHT_NO).inOrder()
        val nextProcess = mutableListOf<Int>()
        aSync().start { nextProcess += it }
        runCurrent()
        assertThat(nextProcess).isEmpty()
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun `below API 31 there is nothing to tell`() = runTest {
        aSync().start { told += it }
        runCurrent()
        assertThat(told).isEmpty()
    }
}
