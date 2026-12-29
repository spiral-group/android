/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import com.bumble.appyx.core.modality.AncestryInfo
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.utils.customisations.NodeCustomisationDirectoryImpl
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralinvite.api.SpiralInviteEntryPoint
import io.element.android.features.spiralinvite.impl.SpiralInviteFlowNode.NavTarget
import io.element.android.features.spiralinvite.impl.everyone.EveryoneNode
import io.element.android.features.spiralinvite.impl.everyone.EveryonePresenter
import io.element.android.features.spiralinvite.impl.everyone.JoinedDays
import io.element.android.libraries.androidutils.clipboard.FakeClipboardHelper
import io.element.android.libraries.architecture.AssistedNodeFactory
import io.element.android.libraries.architecture.NodeFactoriesBindings
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.node.FakeParentNode
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** Everyone you invited opens over Invite to Spiral, and a profile opens from both (1.0.1). */
class SpiralInviteFlowNodeTest : RobolectricTest() {
    private val made = mutableMapOf<String, List<Plugin>>()
    private val opened = mutableListOf<UserId>()

    private val platform = InvitePlatform(came = 0)
    private val profiles = ProfilesClient()
    private val store = InviteStore(platform.client, profiles)

    private val graph = NodeFactoriesBindings {
        mapOf(
            SpiralInviteNode::class to AssistedNodeFactory { buildContext, plugins ->
                made["root"] = plugins
                val presenter = SpiralInvitePresenter(
                    platform = platform.client,
                    store = store,
                    matrixClient = profiles,
                    spiralLinks = SpiralLinks("spiral.md"),
                    clipboardHelper = FakeClipboardHelper(),
                    snackbarDispatcher = SnackbarDispatcher(),
                )
                SpiralInviteNode(buildContext, plugins, presenter, SnackbarDispatcher())
            },
            EveryoneNode::class to AssistedNodeFactory { buildContext, plugins ->
                made["everyone"] = plugins
                EveryoneNode(buildContext, plugins, EveryonePresenter(store, JoinedDays(FakeDateFormatter(), FakeSystemClock())))
            },
        )
    }

    private val callback = object : SpiralInviteEntryPoint.Callback {
        override fun openUser(userId: UserId) {
            opened += userId
        }
    }

    private val flow = SpiralInviteFlowNode(
        buildContext = BuildContext(AncestryInfo.Child(anchor = FakeParentNode(graph)), savedStateMap = null, NodeCustomisationDirectoryImpl()),
        plugins = listOf(callback),
    ).apply { onBuilt() }

    private fun resolving(navTarget: NavTarget) {
        flow.resolve(navTarget, BuildContext.root(null))
    }

    @Test
    fun `the page opens on its root, and the way to everybody pushes theirs`() {
        assertThat(flow.backstack.activeElement).isEqualTo(NavTarget.Root)
        resolving(NavTarget.Root)
        val root = made.getValue("root").filterIsInstance<SpiralInviteNode.Callback>().single()
        root.openUser(personId(0))
        assertThat(opened).containsExactly(personId(0))
        root.openEveryone()
        assertThat(flow.backstack.elements.value.map { it.key.navTarget }).containsExactly(NavTarget.Root, NavTarget.Everyone).inOrder()
        assertThat(flow.backstack.activeElement).isEqualTo(NavTarget.Everyone)
    }

    @Test
    fun `a person among everybody opens their profile`() {
        resolving(NavTarget.Everyone)
        made.getValue("everyone").filterIsInstance<SpiralInviteEntryPoint.Callback>().single().openUser(personId(7))
        assertThat(opened).containsExactly(personId(7))
    }
}
