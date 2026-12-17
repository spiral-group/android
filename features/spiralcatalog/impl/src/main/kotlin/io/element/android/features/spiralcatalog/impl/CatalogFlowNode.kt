/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl

import android.os.Parcelable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.spiralcatalog.api.SpiralCatalogEntryPoint
import io.element.android.features.spiralcatalog.impl.catalogue.SpiralCatalogMemory
import io.element.android.features.spiralcatalog.impl.catalogue.SpiralCatalogNode
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogStore
import io.element.android.features.spiralcatalog.impl.post.SpiralCatalogHandOffs
import io.element.android.features.spiralcatalog.impl.post.SpiralCatalogPostNode
import io.element.android.features.spiralcatalog.impl.ui.StoreCatalogStills
import io.element.android.features.spiralcatalog.impl.yours.SpiralYoursNode
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.libraries.architecture.BackstackView
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.createNode
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.designsystem.utils.snackbar.LocalSnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.parcelize.Parcelize

/**
 * The catalogue as a back stack over the room (I7 § 1.1 step 4, § 6): the catalogue at its root, a template's page and «Yours» pushed over
 * it. Back on the root closes the flow, as ✕ does; Back on a pushed page pops it. Targets hold ids only.
 */
@ContributesNode(RoomScope::class)
@AssistedInject
class CatalogFlowNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    store: SpiralCatalogStore,
) : BaseFlowNode<CatalogFlowNode.NavTarget>(
    backstack = BackStack(
        initialElement = NavTarget.Catalogue,
        savedStateMap = buildContext.savedStateMap,
    ),
    buildContext = buildContext,
    plugins = plugins,
) {
    private val callback: SpiralCatalogEntryPoint.Callback = callback()

    // The read catalogue and its decoded stills, for the flow's life: the catalogue and each page it pushes show them at once
    private val memory = SpiralCatalogMemory()
    private val stills = StoreCatalogStills(store)

    /** What the catalogue and its pages hand to the room (I7 § 6): the room's thread, its post, the Agents tab. */
    private val handOffs = object : SpiralCatalogHandOffs {
        override fun startThread(agent: UserId, openers: SpiralThreadOpeners) = callback.onStartThread(agent, openers)

        override fun published(roomName: String, postId: EventId) {
            isClosing = true
            callback.onPublished(postId)
        }

        override fun showAgents() {
            isClosing = true
            callback.onShowAgents()
        }
    }

    // Closed for the room or the Agents tab: a line posted now is theirs to show, not this flow's on its way out
    private var isClosing by mutableStateOf(false)

    // A link to one template opens its page over the catalogue, once: a restored stack already holds it
    private val linkedItemId = inputs<SpiralCatalogEntryPoint.Params>().templateId?.takeIf { buildContext.savedStateMap == null }

    override fun onBuilt() {
        super.onBuilt()
        linkedItemId?.let { backstack.push(NavTarget.Post(it)) }
    }

    sealed interface NavTarget : Parcelable {
        @Parcelize
        data object Catalogue : NavTarget

        /** A template's page, in a pager over the shelf it lives in, as iOS's `homeSection`, wherever its card was tapped (I7b). */
        @Parcelize
        data class Post(val itemId: String) : NavTarget

        /** The person's drafting threads (I7c). */
        @Parcelize
        data object Yours : NavTarget
    }

    override fun resolve(navTarget: NavTarget, buildContext: BuildContext): Node = when (navTarget) {
        NavTarget.Catalogue -> createNode<SpiralCatalogNode>(
            buildContext,
            listOf(
                SpiralCatalogNode.Callback(
                    onClose = callback::onClose,
                    onOpen = { itemId -> backstack.push(NavTarget.Post(itemId)) },
                    onYours = { backstack.push(NavTarget.Yours) },
                    memory = memory,
                    stills = stills,
                    handOffs = handOffs,
                ),
            ),
        )
        is NavTarget.Post -> createNode<SpiralCatalogPostNode>(
            buildContext,
            listOf(
                SpiralCatalogPostNode.Inputs(
                    itemId = navTarget.itemId,
                    memory = memory,
                    stills = stills,
                    handOffs = handOffs,
                    // A page is always over the catalogue, a link's too
                    onBack = { backstack.pop() },
                ),
            ),
        )
        NavTarget.Yours -> createNode<SpiralYoursNode>(buildContext)
    }

    /** The flow's pages, the room's sheets over them, and the catalogue's lines (the room's own snackbar is under the catalogue). */
    @Composable
    override fun View(modifier: Modifier) {
        Box(modifier) {
            BackstackView()
            callback.Overlays()
            if (!isClosing) {
                val message by LocalSnackbarDispatcher.current.collectSnackbarMessageAsState()
                SnackbarHost(rememberSnackbarHostState(message), Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
            }
        }
    }
}
