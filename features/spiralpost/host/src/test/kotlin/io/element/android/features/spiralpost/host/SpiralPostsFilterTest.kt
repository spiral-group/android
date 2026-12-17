/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.process.verifyFilterAdded
import org.junit.Test

/** Every app process carries the zygote's filter: only a count grown by exactly ours proves the install (review M1). */
class SpiralPostsFilterTest {
    @Test
    fun `an install that added one filter passes`() {
        assertThat(verifyFilterAdded(before = 1, after = 2)).isNull()
    }

    @Test
    fun `an install that added nothing fails, though the process is filtered by the zygote`() {
        assertThat(verifyFilterAdded(before = 1, after = 1)).isEqualTo("probe: 1 seccomp filters before the install, 1 after")
    }

    @Test
    fun `a count readable only on one side, or one that grew by more, fails`() {
        assertThat(verifyFilterAdded(before = null, after = 2)).isNotNull()
        assertThat(verifyFilterAdded(before = 1, after = null)).isNotNull()
        assertThat(verifyFilterAdded(before = 1, after = 3)).isNotNull()
    }

    @Test
    fun `a kernel before 5_9 counts no filters, and the socket probes decide alone`() {
        assertThat(verifyFilterAdded(before = null, after = null)).isNull()
    }
}
