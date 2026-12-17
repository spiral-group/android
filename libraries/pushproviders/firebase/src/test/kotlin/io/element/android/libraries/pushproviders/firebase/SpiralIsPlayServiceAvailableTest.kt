/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.pushproviders.firebase

import com.google.common.truth.Truth.assertThat
import io.element.android.services.toolbox.test.strings.FakeStringProvider
import io.mockk.every
import io.mockk.mockk
import org.junit.Test

class SpiralIsPlayServiceAvailableTest {
    private val delegate = mockk<DefaultIsPlayServiceAvailable> {
        every { isAvailable() } returns true
    }

    @Test
    fun `without a Firebase project the Play services do not count`() {
        val sut = SpiralIsPlayServiceAvailable(FakeStringProvider(defaultResult = ""), delegate)
        assertThat(sut.isAvailable()).isFalse()
    }

    @Test
    fun `with a Firebase project the Play services decide`() {
        val sut = SpiralIsPlayServiceAvailable(FakeStringProvider(defaultResult = "1:1:android:1"), delegate)
        assertThat(sut.isAvailable()).isTrue()
        every { delegate.isAvailable() } returns false
        assertThat(sut.isAvailable()).isFalse()
    }
}
