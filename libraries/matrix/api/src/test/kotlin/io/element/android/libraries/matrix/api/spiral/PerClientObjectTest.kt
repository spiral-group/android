/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Test

class PerClientObjectTest {
    private class Made(val client: Any)

    private val objects = PerClientObject<Made>()

    @Test
    fun `the session graphs made over one client get the one object the first made, another client its own`() {
        val client = FakeMatrixClient(sessionCoroutineScope = CoroutineScope(SupervisorJob()))
        var made = 0
        fun make(): Made {
            made++
            return Made(client)
        }
        val first = objects.of(client, ::make)
        val again = objects.of(client, ::make)
        val other = objects.of(FakeMatrixClient(sessionCoroutineScope = CoroutineScope(SupervisorJob())), ::make)

        assertThat(again).isSameInstanceAs(first)
        assertThat(other).isNotSameInstanceAs(first)
        assertThat(made).isEqualTo(2)
    }

    @Test
    fun `an object that holds its client goes when the client's session scope ends, a sign-out`() {
        val scope = CoroutineScope(SupervisorJob())
        val client = FakeMatrixClient(sessionCoroutineScope = scope)
        val first = objects.of(client) { Made(client) }

        scope.cancel()

        assertThat(objects.of(client) { Made(client) }).isNotSameInstanceAs(first)
    }

    @Test
    fun `the graphs over a client whose session scope has ended share one object, not the one of its live scope`() {
        val scope = CoroutineScope(SupervisorJob())
        val client = FakeMatrixClient(sessionCoroutineScope = scope)
        val live = objects.of(client) { Made(client) }
        scope.cancel()
        var made = 0
        fun make(): Made {
            made++
            return Made(client)
        }

        val first = objects.of(client, ::make)
        val again = objects.of(client, ::make)

        assertThat(first).isNotSameInstanceAs(live)
        assertThat(again).isSameInstanceAs(first)
        assertThat(made).isEqualTo(1)
    }
}
