/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.impl.spiral

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.userprofile.api.UserProfileState
import io.element.android.features.userprofile.api.spiral.AgentBlockRow
import io.element.android.features.userprofile.api.spiral.EraseMemoryState
import io.element.android.features.userprofile.api.spiral.SpiralAgentProfile
import io.element.android.features.userprofile.api.spiral.SpiralProfileEvent
import io.element.android.features.userprofile.api.spiral.SpiralProfilePresenterFactory
import io.element.android.features.userprofile.api.spiral.SpiralProfileState
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.isPausedOrUnknown
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.model.toState
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.ui.spiral.PeoplePresence
import io.element.android.libraries.matrix.ui.spiral.collectPerson
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.people.AgentOwnershipState
import io.element.android.libraries.spiralrules.people.AgentProfileRules
import io.element.android.libraries.spiralrules.people.AgentRoleLine
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Spiral's part of a profile page (A16-3 § 5.1) over Element's [profile]: whose an agent is and what that offers, the person's own read
 * of the profile for the placeholders, erasing what the person's assistants know of someone, and the blocks the agents asked for.
 */
@AssistedInject
class SpiralProfilePresenter(
    @Assisted private val userId: UserId,
    @Assisted private val profile: Presenter<UserProfileState>,
    private val client: MatrixClient,
    private val agentsStore: AgentsStore,
    private val agentsRepository: AgentsRepository,
    private val platform: AgentPlatformClient,
    private val eraser: SpiralContactMemoryEraser,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val peoplePresence: PeoplePresence,
) : Presenter<SpiralProfileState> {
    @AssistedFactory
    fun interface Factory {
        fun create(userId: UserId, profile: Presenter<UserProfileState>): SpiralProfilePresenter
    }

    private val kind = SpiralAgentId.kind(userId.value)

    @Composable
    override fun present(): SpiralProfileState {
        val coroutineScope = rememberCoroutineScope()
        val snackbarMessage by snackbarDispatcher.collectSnackbarMessageAsState()
        // The session's profile page shows no snackbar of Element's own
        val profileState = profile.present().let { it.copy(snackbarMessage = it.snackbarMessage ?: snackbarMessage) }
        val isLoading by produceState(initialValue = true) {
            // Element's presenter reads it too; the second read is answered from the cache. A failure shows the id.
            client.getProfile(userId)
            value = false
        }
        // Whose an agent is is read while its page is there
        DisposableEffect(Unit) {
            val shownSpaces = kind?.let { agentsStore.show(AgentsResource.Spaces) }
            onDispose { shownSpaces?.close() }
        }
        val ownership by remember { if (kind != null) agentsStore.ownership(userId) else emptyFlow() }
            .collectAsState(initial = AgentOwnership.Unknown(isReading = true))
        val agent = kind?.let { agentProfile(it, ownership.toState()) }
        // Not one's own: nobody asks the server for their own presence
        val presence = peoplePresence.collectPerson(
            user = userId.takeUnless { profileState.isCurrentUser },
            isAgentPaused = if (kind == null) false else ownership.isPausedOrUnknown(),
            // Not while another screen is over it
            lifecycle = LocalLifecycleOwner.current.lifecycle,
        )
        val name = profileState.userName ?: userId.value

        val isOwnProfile = profileState.isCurrentUser
        var erase by remember { mutableStateOf<EraseMemoryState>(EraseMemoryState.Offered) }
        val eraseState = when {
            isOwnProfile -> EraseMemoryState.Hidden
            agent != null && !AgentProfileRules.offersErase(ownership.toState()) -> EraseMemoryState.Hidden
            else -> erase
        }

        var shown by remember { mutableIntStateOf(0) }
        var blocks by remember { mutableStateOf<ImmutableList<AgentBlockRow>>(persistentListOf()) }
        // The first answer, or failure, of the agents' blocks
        var blocksAnswered by remember { mutableStateOf(false) }
        var unblockAsked by remember { mutableStateOf<AgentBlockRow?>(null) }
        LaunchedEffect(shown) {
            if (shown == 0 || isOwnProfile) return@LaunchedEffect
            when (val read = platform.me.listMyBlocks(userId.value)) {
                is AgentPlatformResult.Success -> {
                    val unblocking = blocks.filter { it.isUnblocking }.map { it.agentId }.toSet()
                    blocks = read.value.blocks
                        .map { AgentBlockRow(agentId = it.agentId, agentName = it.agentName, isUnblocking = it.agentId in unblocking) }
                        .toImmutableList()
                }
                // What was shown stays: a failed read is never «no blocks»
                is AgentPlatformResult.Failure -> Timber.w(read.error, "The agents' blocks of a person couldn't be read")
            }
            blocksAnswered = true
        }

        fun snackbar(resId: Int, vararg arguments: String) {
            snackbarDispatcher.post(SnackbarMessage(resId, spiralText = SpiralSnackbarText.Text(resId, arguments.toList())))
        }

        fun eraseMemory() = coroutineScope.launch {
            erase = EraseMemoryState.Running
            try {
                eraser.erase(userId, name)
            } finally {
                erase = EraseMemoryState.Offered
            }
        }

        fun unblock(row: AgentBlockRow) = coroutineScope.launch {
            blocks = blocks.map { if (it.agentId == row.agentId) it.copy(isUnblocking = true) else it }.toImmutableList()
            when (agentsRepository.unblock(AgentId.of(row.agentId), userId.value)) {
                is AgentsResult.Success -> {
                    blocks = blocks.filterNot { it.agentId == row.agentId }.toImmutableList()
                    snackbar(SpiralStrings.screen_room_member_details_agent_unblock_done, row.agentName)
                }
                is AgentsResult.Failure -> {
                    blocks = blocks.map { if (it.agentId == row.agentId) it.copy(isUnblocking = false) else it }.toImmutableList()
                    snackbar(SpiralStrings.screen_room_member_details_agent_unblock_failed)
                }
            }
        }

        fun handleEvent(event: SpiralProfileEvent) {
            when (event) {
                SpiralProfileEvent.Shown -> shown++
                SpiralProfileEvent.EraseMemory -> if (eraseState == EraseMemoryState.Offered) erase = EraseMemoryState.Confirming
                SpiralProfileEvent.DismissEraseMemory -> if (erase == EraseMemoryState.Confirming) erase = EraseMemoryState.Offered
                SpiralProfileEvent.ConfirmEraseMemory -> if (erase == EraseMemoryState.Confirming) eraseMemory()
                is SpiralProfileEvent.UnblockForAgent -> {
                    // One at a time
                    if (blocks.none { it.isUnblocking }) unblockAsked = blocks.firstOrNull { it.agentId == event.agentId }
                }
                SpiralProfileEvent.DismissUnblockForAgent -> unblockAsked = null
                SpiralProfileEvent.ConfirmUnblockForAgent -> {
                    val row = unblockAsked
                    unblockAsked = null
                    if (row != null && blocks.none { it.isUnblocking }) unblock(row)
                }
            }
        }

        return SpiralProfileState(
            profile = profileState,
            isLoading = isLoading,
            agent = agent,
            memory = eraseState,
            agentBlocks = blocks,
            areRowsLoading = !isOwnProfile && (!blocksAnswered || profileState.offersBlock == null || agent?.isReadingOwnership == true),
            unblockAsked = unblockAsked,
            presence = presence,
            hasPresenceLine = !isOwnProfile && client.spiral.accountKind(userId.value) != SpiralAccountKind.BRIDGE,
            eventSink = ::handleEvent,
        )
    }

    private fun agentProfile(kind: SpiralAgentId.Kind, ownership: AgentOwnershipState) = SpiralAgentProfile(
        isAssistant = AgentProfileRules.roleLine(kind) == AgentRoleLine.Assistant,
        isReadingOwnership = ownership == AgentOwnershipState.Reading,
        isOwn = ownership == AgentOwnershipState.OwnAssistant || ownership == AgentOwnershipState.OwnOther,
    )
}

@ContributesBinding(SessionScope::class)
class DefaultSpiralProfilePresenterFactory(
    private val factory: SpiralProfilePresenter.Factory,
) : SpiralProfilePresenterFactory {
    override fun create(userId: UserId, profile: Presenter<UserProfileState>): Presenter<SpiralProfileState> = factory.create(userId, profile)
}
