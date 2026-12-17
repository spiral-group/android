/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.catalogue

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogIntroduction
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogStore
import io.element.android.features.spiralcatalog.impl.post.CatalogAgentPicker
import io.element.android.features.spiralcatalog.impl.post.SpiralCatalogHandOffs
import io.element.android.features.spiralcatalog.impl.ui.CatalogStills
import io.element.android.features.spiralcatalog.impl.ui.LocalCatalogStills
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.androidutils.system.openGooglePlay
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.spiralrules.people.SpiralAgentId

/** The catalogue's root: the introduction on a first visit, then the shelves, chips and search (I7 § 1.2, § 1.3). */
@ContributesNode(RoomScope::class)
@AssistedInject
class SpiralCatalogNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    room: BaseRoom,
    private val store: SpiralCatalogStore,
    introduction: SpiralCatalogIntroduction,
    agentsStore: AgentsStore,
    private val buildMeta: BuildMeta,
) : Node(buildContext, plugins = plugins) {
    /**
     * ✕ closes the catalogue; a card opens its template's page by id; «Yours» lists the person's threads. The read catalogue, its stills
     * and the hand-offs are the flow's, shared with the pages it pushes.
     */
    class Callback(
        val onClose: () -> Unit,
        val onOpen: (itemId: String) -> Unit,
        val onYours: () -> Unit,
        val memory: SpiralCatalogMemory,
        val stills: CatalogStills,
        val handOffs: SpiralCatalogHandOffs,
    ) : NodeInputs

    private val callback = inputs<Callback>()

    // The shelves are ordered once per open, for the people the room has loaded now (it loads them when it opens)
    private val presenter = SpiralCatalogPresenter(
        people = catalogPeople(room.membersStateFlow.value.roomMembers()),
        store = store,
        introduction = introduction,
        agentsStore = agentsStore,
        // Kept by the flow, which lives while a page covers the catalogue: Back finds it read, and a page finds it too
        memory = callback.memory,
        handOffs = callback.handOffs,
    )

    @Composable
    override fun View(modifier: Modifier) {
        val context = LocalContext.current
        val state = presenter.present()
        CompositionLocalProvider(LocalCatalogStills provides callback.stills) {
            SpiralCatalogView(
                state = state,
                onClose = callback.onClose,
                onOpen = { callback.onOpen(it.id) },
                onYours = callback.onYours,
                onAgentMakes = { query -> state.eventSink(SpiralCatalogEvent.DescribeNew(query)) },
                onUpdate = { context.openGooglePlay(buildMeta.applicationId) },
                modifier = modifier,
            )
        }
        state.agentPicker?.let { agents ->
            CatalogAgentPicker(
                agents = agents,
                onPick = { state.eventSink(SpiralCatalogEvent.PickAgent(it.userId)) },
                onDismiss = { state.eventSink(SpiralCatalogEvent.DismissPicker) },
            )
        }
    }
}

/**
 * The people a room's shelves are ordered for: its joined members, agents aside. None when the members aren't loaded, or when one or none
 * is left, which is a roster not loaded yet as `SpiralPostMembers` reads it: the index's order then.
 */
internal fun catalogPeople(members: List<RoomMember>?): Int? =
    members?.count { it.membership == RoomMembershipState.JOIN && SpiralAgentId.kind(it.userId.value) == null }?.takeIf { it > 1 }
