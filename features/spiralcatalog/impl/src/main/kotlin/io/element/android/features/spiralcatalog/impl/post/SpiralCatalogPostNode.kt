/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.spiralcatalog.impl.catalogue.SpiralCatalogMemory
import io.element.android.features.spiralcatalog.impl.catalogue.catalogPeople
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogStore
import io.element.android.features.spiralcatalog.impl.ui.CatalogStills
import io.element.android.features.spiralcatalog.impl.ui.LocalCatalogStills
import io.element.android.features.spiralpost.api.LocalSpiralPostTimeline
import io.element.android.features.spiralpost.api.SpiralAppPublisher
import io.element.android.features.spiralpost.api.SpiralPostTimeline
import io.element.android.features.spiralpost.api.SpiralRefusalSends
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts

/**
 * A template's page over the catalogue (I7 § 1.4): its presenter, and the one post it tries, in a timeline of its own that follows the
 * page's lifecycle ([CatalogLiveCard]). Its Send goes into the room through the room's resolve sheet, as a draft's send does.
 */
@ContributesNode(RoomScope::class)
@AssistedInject
class SpiralCatalogPostNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    room: BaseRoom,
    store: SpiralCatalogStore,
    files: SpiralCatalogTemplateFiles,
    artifacts: SpiralPostArtifacts,
    publisher: SpiralAppPublisher,
    agentsStore: AgentsStore,
    snackbarDispatcher: SnackbarDispatcher,
    timelines: SpiralPostTimeline.Factory,
    sheet: SpiralSendRefusalSheet,
    refusalSends: SpiralRefusalSends,
    sends: SpiralCatalogSends,
) : Node(buildContext, plugins = plugins) {
    /** The template's id, what the flow shares with the catalogue, and Back. */
    class Inputs(
        val itemId: String,
        val memory: SpiralCatalogMemory,
        val stills: CatalogStills,
        val handOffs: SpiralCatalogHandOffs,
        val onBack: () -> Unit,
    ) : NodeInputs

    private val inputs = inputs<Inputs>()

    private val card = CatalogLiveCard(timelines)

    private val presenter = SpiralCatalogPostPresenter(
        itemId = inputs.itemId,
        // The shelf a room of this many sees, as the catalogue ordered it
        people = catalogPeople(room.membersStateFlow.value.roomMembers()),
        room = room,
        roomName = room.info().name ?: room.roomId.value,
        store = store,
        memory = inputs.memory,
        files = files,
        artifacts = artifacts,
        publisher = publisher,
        agentsStore = agentsStore,
        handOffs = inputs.handOffs,
        sends = sends,
        snackbarDispatcher = snackbarDispatcher,
        refusalSends = refusalSends,
        sheet = sheet,
        // The page is over the catalogue, a link's too: going back to it opens the catalogue
        onNoPage = { inputs.onBack() },
    )

    init {
        lifecycle.addObserver(card)
    }

    @Composable
    override fun View(modifier: Modifier) {
        val state = presenter.present()
        CompositionLocalProvider(
            LocalCatalogStills provides inputs.stills,
            LocalSpiralPostTimeline provides card.timeline,
        ) {
            SpiralCatalogPostView(state = state, onBack = inputs.onBack, modifier = modifier)
            // The post's viewer, over the page while it is open full screen (W9 § 4.8)
            card.timeline.Viewer(over = {})
        }
    }
}
