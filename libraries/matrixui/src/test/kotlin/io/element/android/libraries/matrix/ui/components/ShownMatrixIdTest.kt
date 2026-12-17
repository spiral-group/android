/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ShownMatrixIdTest {
    @Test
    fun `a user ID or a room alias shown in place of a name is an ID`() {
        assertThat(isShownMatrixId("@alice:server.org")).isTrue()
        assertThat(isShownMatrixId("#garden:server.org")).isTrue()
    }

    @Test
    fun `a name, a localised line or nothing is not`() {
        assertThat(isShownMatrixId("Alice")).isFalse()
        assertThat(isShownMatrixId("آلیس")).isFalse()
        assertThat(isShownMatrixId("از قبل عضو است")).isFalse()
        assertThat(isShownMatrixId("@room")).isFalse()
        assertThat(isShownMatrixId("")).isFalse()
        assertThat(isShownMatrixId(null)).isFalse()
    }
}
