/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.yours

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.spiralcatalog.api.SpiralCatalogThreads
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.agents.api.personalAgents
import io.element.android.libraries.androidutils.toast.ToastHelper
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * «Yours», pushed over the catalogue (I7 § 1.5). Its threads open over the room the catalogue is over, through the room's side of them
 * ([SpiralCatalogThreads]), so Back comes back here. «Describe a new one» asks which agent when the person has several, as «Interactive
 * post» does; with none, or agents that can't be read, it says so.
 */
@ContributesNode(RoomScope::class)
@AssistedInject
class SpiralYoursNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val room: BaseRoom,
    client: MatrixClient,
    artifacts: SpiralPostArtifacts,
    private val agentsStore: AgentsStore,
    formats: SpiralRequestBodyFormats,
    private val threads: SpiralCatalogThreads,
    private val toastHelper: ToastHelper,
    snackbarDispatcher: SnackbarDispatcher,
) : Node(buildContext, plugins = plugins) {
    private val agentChoice = MutableStateFlow<ImmutableList<AgentCard>?>(null)
    private var describing: Job? = null

    private val navigator = object : SpiralYoursNavigator {
        // The room is this scope's: the catalogue's, where the post goes
        override fun openThread(dmRoomId: RoomId, threadId: ThreadId, publishRoomId: RoomId) = threads.open(dmRoomId.value, threadId.value)

        override fun describeNew() {
            if (describing?.isActive == true) return
            describing = lifecycleScope.launch {
                val agents = agentsStore.personalAgents().getOrElse {
                    return@launch toastHelper.show(SpiralStrings.screen_room_interactive_post_agents_failure)
                }
                when (agents.size) {
                    0 -> toastHelper.show(SpiralStrings.screen_room_interactive_post_no_agents)
                    1 -> threads.startNew(agents.single().userId.value)
                    else -> agentChoice.value = agents.toImmutableList()
                }
            }
        }
    }

    private val presenter = SpiralYoursPresenter(
        publishRoomId = room.roomId,
        dms = AgentsStoreSpiralYoursDms(agentsStore),
        client = client,
        artifacts = artifacts,
        formats = formats,
        navigator = navigator,
        starting = threads.starting,
        snackbarDispatcher = snackbarDispatcher,
    )

    @Composable
    override fun View(modifier: Modifier) {
        val state = presenter.present()
        val roomInfo by room.roomInfoFlow.collectAsState()
        val agents by agentChoice.collectAsState()
        SpiralYoursView(
            state = state,
            roomName = roomInfo.name ?: room.roomId.value,
            agents = agents,
            onPickAgent = { agent ->
                agentChoice.value = null
                threads.startNew(agent.userId.value)
            },
            onDismissAgents = { agentChoice.value = null },
            onBack = ::navigateUp,
            modifier = modifier,
        )
    }
}
