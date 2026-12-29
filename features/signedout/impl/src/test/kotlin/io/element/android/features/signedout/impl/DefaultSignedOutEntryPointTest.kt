/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.signedout.impl

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.tests.testutils.node.TestParentNode
import org.junit.Rule
import org.junit.Test

class DefaultSignedOutEntryPointTest {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `test node builder`() {
        val entryPoint = DefaultSignedOutEntryPoint()
        val parentNode = TestParentNode.create { buildContext, plugins ->
            SignedOutFlowNode(
                buildContext = buildContext,
                plugins = plugins,
                sessionStore = InMemorySessionStore(),
            )
        }
        val result = entryPoint.createNode(
            parentNode = parentNode,
            buildContext = BuildContext.root(null),
        )
        assertThat(result).isInstanceOf(SignedOutFlowNode::class.java)
    }

    // AGENT-PLATFORM: the one session's signed-out page, which Spiral's notices open (SpiralNoticeFlowNode)
    @Test
    fun `a session's node is its signed-out page, for that session`() {
        val entryPoint = DefaultSignedOutEntryPoint()
        var inputs: List<Plugin> = emptyList()
        val parentNode = TestParentNode.create { buildContext, plugins ->
            inputs = plugins
            SignedOutNode(
                buildContext = buildContext,
                plugins = plugins,
                presenterFactory = { sessionId -> createSignedOutPresenter(sessionId = sessionId) },
            )
        }
        val result = entryPoint.createSessionNode(
            parentNode = parentNode,
            buildContext = BuildContext.root(null),
            sessionId = A_SESSION_ID,
        )
        assertThat(result).isInstanceOf(SignedOutNode::class.java)
        assertThat(inputs).contains(SignedOutNode.Inputs(A_SESSION_ID))
    }
}
