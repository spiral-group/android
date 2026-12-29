/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import com.google.common.truth.Truth.assertThat
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraphFactory
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** A session has one store, which its two pages share, and another session has another: one account's people never reach the next. */
class InviteStoreScopeTest {
    @SingleIn(SessionScope::class)
    @DependencyGraph
    interface SessionLikeGraph {
        val store: InviteStore

        @DependencyGraph.Factory
        fun interface Factory {
            fun create(@Provides platform: AgentPlatformClient, @Provides matrixClient: MatrixClient): SessionLikeGraph
        }
    }

    private fun session(came: Int) = createGraphFactory<SessionLikeGraph.Factory>().create(InvitePlatform(came).client, ProfilesClient())

    @Test
    fun `what one session read is there for both its pages, and not for another session`() = runTest {
        val session = session(came = 4)
        val other = session(came = 2)
        assertThat(session.store.readNewest(faces = 1)).isTrue()
        assertThat(session.store.joined?.people).hasSize(4)
        assertThat(session.store.userOf(personId(0))).isNotNull()
        assertThat(other.store.joined).isNull()
        assertThat(other.store.userOf(personId(0))).isNull()
    }
}
