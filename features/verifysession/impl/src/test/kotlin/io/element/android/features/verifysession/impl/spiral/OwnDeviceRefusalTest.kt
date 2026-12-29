/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)

package io.element.android.features.verifysession.impl.spiral

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runAndroidComposeUiTest
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import com.google.common.truth.Truth.assertThat
import io.element.android.features.enterprise.test.FakeSessionEnterpriseService
import io.element.android.libraries.matrix.api.spiral.verification.SpiralVerificationFailure
import io.element.android.libraries.matrix.api.verification.SessionVerificationService
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.verification.FakeSessionVerificationService
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

/** The words of a person's verification that stopped over a device of one's own, and the way to it. */
class OwnDeviceRefusalTest : RobolectricTest() {
    @Test
    fun `it is said of a person's verification that failed for this reason, with the page asked for before`() = runTest {
        val service = FakeSessionVerificationService()
        var isOfPerson by mutableStateOf(true)
        var hasFailed by mutableStateOf(false)
        val presenter = anOwnDeviceRefusalPresenter(service)
        val shown = mutableListOf<OwnDeviceRefusal?>()
        backgroundScope.launch { moleculeFlow(RecompositionMode.Immediate) { presenter.present(isOfPerson, hasFailed) }.toList(shown) }
        fun shownAfter(change: () -> Unit): OwnDeviceRefusal? {
            Snapshot.withMutableSnapshot(change)
            advanceTimeBy(100.milliseconds)
            return shown.last()
        }
        assertThat(shownAfter {}).isNull()
        service.spiralFailure = SpiralVerificationFailure.OwnDevicesUnconfirmed
        assertThat(shownAfter { hasFailed = true }).isEqualTo(OwnDeviceRefusal("tweaked https://account"))
        // Its first look had the page: the button doesn't come later than the words
        assertThat(shown.filterNotNull()).hasSize(1)
        // The next attempt, which the other person declined
        assertThat(shownAfter { hasFailed = false }).isNull()
        service.spiralFailure = SpiralVerificationFailure.Other
        assertThat(shownAfter { hasFailed = true }).isNull()
        // A session of one's own: Element's words stand
        shownAfter { hasFailed = false }
        service.spiralFailure = SpiralVerificationFailure.OwnDevicesUnconfirmed
        assertThat(
            shownAfter {
                isOfPerson = false
                hasFailed = true
            }
        ).isNull()
    }

    @Test
    fun `it says that a device of one's own is the reason, and its button opens the devices`() = runAndroidComposeUiTest<ComponentActivity> {
        val opened = mutableListOf<String>()
        var done = 0
        var refusal by mutableStateOf(OwnDeviceRefusal("https://account"))
        setContent { OwnDeviceRefusalView(refusal, onOpenDevices = { opened += it }, onDone = { done++ }) }
        onNodeWithText(WORDS, substring = true).assertExists()
        onNodeWithText("Devices & sessions").performClick()
        assertThat(opened).containsExactly("https://account")
        assertThat(done).isEqualTo(0)
        onNodeWithText("Done").performClick()
        assertThat(done).isEqualTo(1)
        // Without the page's address the words stand alone
        refusal = OwnDeviceRefusal(null)
        waitForIdle()
        onNodeWithText(WORDS, substring = true).assertExists()
        onNodeWithText("Devices & sessions").assertDoesNotExist()
        onNodeWithText("Done").performClick()
        assertThat(done).isEqualTo(2)
    }

    private companion object {
        const val WORDS = "One of your devices isn't verified, so you can't verify other people yet."
    }
}

internal fun anOwnDeviceRefusalPresenter(service: SessionVerificationService = FakeSessionVerificationService()) = OwnDeviceRefusalPresenter(
    sessionVerificationService = service,
    matrixClient = FakeMatrixClient(accountManagementUrlResult = { Result.success("https://account") }),
    sessionEnterpriseService = FakeSessionEnterpriseService(tweakMasUrlResult = { "tweaked $it" }),
)
