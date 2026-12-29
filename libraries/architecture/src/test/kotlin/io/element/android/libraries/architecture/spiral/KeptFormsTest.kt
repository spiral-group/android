/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.architecture.spiral

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class KeptFormsTest {
    private val forms = KeptForms()

    @Test
    fun `with no form held a route goes on at once`() = runTest {
        assertThat(forms.awaitNone()).isTrue()
    }

    @Test
    fun `a route waits while a form is held, and goes on when the form lets go`() = runTest {
        forms.hold("report", isHeld = true)
        val route = async { forms.awaitNone() }
        runCurrent()
        assertThat(route.isCompleted).isFalse()

        forms.hold("report", isHeld = false)
        runCurrent()
        assertThat(route.await()).isTrue()
    }

    @Test
    fun `a route waits until every held form has let go`() = runTest {
        forms.hold("report", isHeld = true)
        forms.hold("recovery key", isHeld = true)
        val route = async { forms.awaitNone() }
        forms.hold("report", isHeld = false)
        runCurrent()
        assertThat(route.isCompleted).isFalse()

        forms.hold("recovery key", isHeld = false)
        runCurrent()
        assertThat(route.await()).isTrue()
    }

    @Test
    fun `of two routes that waited only the newer goes on`() = runTest {
        forms.hold("report", isHeld = true)
        val older = async { forms.awaitNone() }
        val newer = async { forms.awaitNone() }
        runCurrent()

        forms.hold("report", isHeld = false)
        runCurrent()
        assertThat(older.await()).isFalse()
        assertThat(newer.await()).isTrue()
    }

    @Test
    fun `a route that comes as the form lets go goes on, and the one that waited doesn't`() = runTest {
        forms.hold("report", isHeld = true)
        val older = async { forms.awaitNone() }
        runCurrent()

        forms.hold("report", isHeld = false)
        // Before the waiting route has run again
        assertThat(forms.awaitNone()).isTrue()
        assertThat(older.await()).isFalse()
    }

    @Test
    fun `letting go of a form never held changes nothing`() = runTest {
        forms.hold("report", isHeld = true)
        forms.hold("other", isHeld = false)
        val route = backgroundScope.async { forms.awaitNone() }
        runCurrent()
        assertThat(route.isCompleted).isFalse()
    }
}
