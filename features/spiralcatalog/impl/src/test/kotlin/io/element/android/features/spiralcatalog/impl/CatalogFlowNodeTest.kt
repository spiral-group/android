/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.SaverScope
import com.bumble.appyx.core.modality.AncestryInfo
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.utils.customisations.NodeCustomisationDirectoryImpl
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcatalog.api.SpiralCatalogEntryPoint
import io.element.android.features.spiralcatalog.impl.CatalogFlowNode.NavTarget
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogLoad
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogStore
import io.element.android.features.spiralcatalog.impl.post.SpiralCatalogPostNode
import io.element.android.features.spiralcatalog.impl.yours.SpiralYoursNode
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.libraries.architecture.AssistedNodeFactory
import io.element.android.libraries.architecture.NodeFactoriesBindings
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.node.FakeParentNode
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** The catalogue flow's pages are reachable (I7 § 1.5, § 5, § 6): «Yours» is its own screen, and a link's template opens on its page. */
class CatalogFlowNodeTest : RobolectricTest() {
    private val made = mutableListOf<Pair<String, List<Plugin>>>()

    private val graph = NodeFactoriesBindings {
        mapOf(
            SpiralYoursNode::class to recording("yours"),
            SpiralCatalogPostNode::class to recording("post"),
        )
    }

    // The node itself needs the room's graph: the factory is the proof it was asked for, with what
    private fun recording(name: String) = AssistedNodeFactory<Node> { _, plugins ->
        made += name to plugins
        throw NotNeeded()
    }

    private class NotNeeded : RuntimeException()

    private fun flow(templateId: String?, savedStateMap: Map<String, Any?>? = null): CatalogFlowNode {
        val buildContext = BuildContext(AncestryInfo.Child(anchor = FakeParentNode(graph)), savedStateMap, NodeCustomisationDirectoryImpl())
        return CatalogFlowNode(
            buildContext = buildContext,
            plugins = listOf(SpiralCatalogEntryPoint.Params(templateId), NoCallback()),
            store = NoStore(),
        ).apply { onBuilt() }
    }

    private fun CatalogFlowNode.resolving(navTarget: NavTarget) {
        try {
            resolve(navTarget, BuildContext.root(null))
        } catch (_: NotNeeded) {
            // Only the factory's call is looked at
        }
    }

    @Test
    fun `Yours is its own screen, not a placeholder`() {
        flow(templateId = null).resolving(NavTarget.Yours)

        assertThat(made.map { it.first }).containsExactly("yours")
    }

    @Test
    fun `the catalogue itself opens on its root, with no page over it`() {
        val flow = flow(templateId = null)

        assertThat(flow.backstack.elements.value.map { it.key.navTarget }).containsExactly(NavTarget.Catalogue)
    }

    @Test
    fun `a link's template opens on its page, over the catalogue`() {
        val flow = flow(templateId = "dots")

        assertThat(flow.backstack.elements.value.map { it.key.navTarget }).containsExactly(NavTarget.Catalogue, NavTarget.Post("dots")).inOrder()
        assertThat(flow.backstack.activeElement).isEqualTo(NavTarget.Post("dots"))
        flow.resolving(NavTarget.Post("dots"))
        assertThat(made.single().second.filterIsInstance<SpiralCatalogPostNode.Inputs>().single().itemId).isEqualTo("dots")
    }

    // The page itself keeps a template on a shelf and hands back one on no shelf (SpiralCatalogPostPresenterTest): its hand-back lands here
    @Test
    fun `a link's page that hands back leaves the catalogue in front`() {
        val flow = flow(templateId = "not-in-the-catalogue")
        flow.resolving(NavTarget.Post("not-in-the-catalogue"))

        made.single().second.filterIsInstance<SpiralCatalogPostNode.Inputs>().single().onBack()

        assertThat(flow.backstack.activeElement).isEqualTo(NavTarget.Catalogue)
    }

    @Test
    fun `a restored flow doesn't open the link's page again`() {
        val saved = flow(templateId = null).saveInstanceState(SaverScope { true })

        val flow = flow(templateId = "dots", savedStateMap = saved)

        assertThat(flow.backstack.elements.value.map { it.key.navTarget }).containsExactly(NavTarget.Catalogue)
    }

    private class NoCallback : SpiralCatalogEntryPoint.Callback {
        override fun onClose() = lambdaError()

        override fun onStartThread(agent: UserId, openers: SpiralThreadOpeners) = lambdaError()

        override fun onPublished(postId: EventId) = lambdaError()

        override fun onShowAgents() = lambdaError()

        @Composable
        override fun Overlays() = Unit
    }

    private class NoStore : SpiralCatalogStore {
        override suspend fun load(): SpiralCatalogLoad = lambdaError()

        override suspend fun still(item: SpiralCatalogItem): ByteArray? = lambdaError()

        override suspend fun module(item: SpiralCatalogItem): ByteArray? = lambdaError()
    }
}
