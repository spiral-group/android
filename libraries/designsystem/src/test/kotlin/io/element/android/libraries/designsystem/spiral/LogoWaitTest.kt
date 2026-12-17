/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class LogoWaitTest {
    private val time = TestTimeSource()
    private val wait = LogoWait(time)

    @Test
    fun `the next owner goes on with the wait of the one before`() {
        assertThat(wait.elapsed()).isEqualTo(Duration.ZERO)
        wait.enter()
        time += 2.seconds
        wait.enter()
        wait.leave()
        time += 2.seconds
        assertThat(wait.elapsed()).isEqualTo(4.seconds)
    }

    @Test
    fun `another wait starts from nothing`() {
        wait.enter()
        time += 2.seconds
        wait.leave()
        assertThat(wait.elapsed()).isEqualTo(Duration.ZERO)
        time += 60.seconds
        wait.enter()
        time += 1.seconds
        assertThat(wait.elapsed()).isEqualTo(1.seconds)
    }
}
