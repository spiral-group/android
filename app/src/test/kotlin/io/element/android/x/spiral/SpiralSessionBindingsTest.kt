/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import android.app.Application
import com.google.common.truth.Truth.assertThat
import dev.zacsweers.metro.createGraphFactory
import io.element.android.features.ftue.impl.spiral.SpiralFtueEntryPoint
import io.element.android.features.logout.impl.spiral.SpiralDirectLogoutView
import io.element.android.features.verifysession.impl.spiral.SpiralOutgoingVerificationEntryPoint
import io.element.android.libraries.eventformatter.impl.SpiralRoomLatestEventFormatter
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.usersearch.impl.SpiralUserRepository
import io.element.android.x.di.AppGraph
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The graph of the app itself: a replacement of Metro's that isn't applied is silent. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SpiralSessionBindingsTest {
    @Test
    fun `a session has Spiral's classes`() {
        val appGraph = createGraphFactory<AppGraph.Factory>().create(RuntimeEnvironment.getApplication())
        val session = appGraph.sessionGraphFactory.create(FakeMatrixClient()) as SpiralSessionBindings
        assertThat(session.userRepository()).isInstanceOf(SpiralUserRepository::class.java)
        assertThat(session.roomLatestEventFormatter()).isInstanceOf(SpiralRoomLatestEventFormatter::class.java)
        // SpiralFtueService itself needs the lock screen's encrypted store, which the JVM hasn't: the first run on the emulator shows it
        assertThat(session.ftueEntryPoint()).isInstanceOf(SpiralFtueEntryPoint::class.java)
        assertThat(session.outgoingVerificationEntryPoint()).isInstanceOf(SpiralOutgoingVerificationEntryPoint::class.java)
        assertThat(session.directLogoutView()).isInstanceOf(SpiralDirectLogoutView::class.java)
    }
}
