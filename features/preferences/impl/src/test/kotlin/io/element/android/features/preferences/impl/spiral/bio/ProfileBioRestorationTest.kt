/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.bio

import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.StateRestorationTester
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** The page recreated, by a rotation or after a process death: what is saved with it is given back to a new one. */
@OptIn(ExperimentalTestApi::class)
class ProfileBioRestorationTest : RobolectricTest() {
    private lateinit var state: ProfileBioState

    private fun restored(server: BioServer, before: () -> Unit, after: () -> Unit) = runAndroidComposeUiTest<ComponentActivity> {
        val restoration = StateRestorationTester(this)
        restoration.setContent { state = ProfileBioPresenter(FakeMatrixClient(spiral = server.client)).present() }
        waitUntil { state.field != ProfileBioField.Loading }
        before()
        waitForIdle()
        restoration.emulateSaveAndRestore()
        waitForIdle()
        after()
    }

    @Test
    fun `what was typed is there, still a change to the saved bio, and nothing is read over it`() {
        val server = BioServer(bio = Result.success("Gardener"))
        restored(
            server,
            before = { state.text.setTextAndPlaceCursorAtEnd("Gardener and hiker") },
            after = {
                assertThat(state.text.text.toString()).isEqualTo("Gardener and hiker")
                assertThat(state.field).isEqualTo(ProfileBioField.Loaded("Gardener"))
                assertThat(state.didChange).isTrue()
            },
        )
        assertThat(server.calls).containsExactly("canSet", "get").inOrder()
    }

    @Test
    fun `a bio emptied, one never set and a failed load stay so`() {
        restored(
            BioServer(bio = Result.success("Gardener")),
            before = { state.text.setTextAndPlaceCursorAtEnd("") },
            after = {
                assertThat(state.text.text.toString()).isEmpty()
                assertThat(state.didChange).isTrue()
            },
        )
        restored(BioServer(), before = {}, after = { assertThat(state.field).isEqualTo(ProfileBioField.Loaded(null)) })
        restored(BioServer(bio = BioServer.failure), before = {}, after = { assertThat(state.field).isEqualTo(ProfileBioField.LoadFailed) })
    }

    @Test
    fun `a page recreated while the bio is read reads it again`() = runAndroidComposeUiTest<ComponentActivity> {
        val server = BioServer(bio = Result.success("Gardener"))
        val restoration = StateRestorationTester(this)
        mainClock.autoAdvance = false
        restoration.setContent { state = ProfileBioPresenter(FakeMatrixClient(spiral = server.client)).present() }
        assertThat(state.field).isEqualTo(ProfileBioField.Loading)
        restoration.emulateSaveAndRestore()
        assertThat(state.field).isEqualTo(ProfileBioField.Loading)
        mainClock.autoAdvance = true
        waitUntil { state.field != ProfileBioField.Loading }
        assertThat(state.field).isEqualTo(ProfileBioField.Loaded("Gardener"))
        assertThat(state.text.text.toString()).isEqualTo("Gardener")
        assertThat(state.didChange).isFalse()
    }
}
