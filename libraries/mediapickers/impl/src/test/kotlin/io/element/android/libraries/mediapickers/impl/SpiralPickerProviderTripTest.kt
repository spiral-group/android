/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediapickers.impl

import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityOptionsCompat
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.spiral.SpiralPickerTrip
import io.element.android.libraries.mediapickers.api.PickerLauncher
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** Element's picker provider as the app uses it: its launch opens the lock screen's picker trip, its answer ends it (N9). */
class SpiralPickerProviderTripTest : RobolectricTest() {
    private val registry = RecordingRegistry()
    private val owner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry = registry
    }

    @After
    fun noTrip() = SpiralPickerTrip.end()

    @Test
    fun `a picker the provider launches opens the trip, and its answer or a cancel ends it`() = runTest {
        val answers = mutableListOf<Uri?>()
        val application = RuntimeEnvironment.getApplication()
        moleculeFlow(RecompositionMode.Immediate) {
            var launcher: PickerLauncher<PickVisualMediaRequest, Uri?>? = null
            CompositionLocalProvider(LocalContext provides application, LocalActivityResultRegistryOwner provides owner) {
                launcher = DefaultPickerProvider(application).registerGalleryImagePicker { answers += it }
            }
            launcher!!
        }.test {
            val launcher = awaitItem()
            launcher.launch()
            assertThat(registry.launched).hasSize(1)
            assertThat(SpiralPickerTrip.isOpen).isTrue()
            // The person cancelled: the picker answers with nothing
            registry.dispatchResult(registry.launched.single(), null as Uri?)
            assertThat(answers).containsExactly(null)
            assertThat(SpiralPickerTrip.isOpen).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private class RecordingRegistry : ActivityResultRegistry() {
        val launched = mutableListOf<Int>()

        override fun <I : Any?, O : Any?> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            launched += requestCode
        }
    }
}
