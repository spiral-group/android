/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.agents.impl.common.agentStatus
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.MessageDeadline
import io.element.android.libraries.agents.api.NamedOwnerDm
import io.element.android.libraries.agents.api.OwnerDmReinvite
import io.element.android.libraries.agents.api.OwnerDmReinviteResult
import io.element.android.libraries.agents.api.WithinDeadline
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentPage
import io.element.android.libraries.agents.api.model.NeedsAction
import io.element.android.libraries.agents.api.namedOwnerDm
import io.element.android.libraries.agents.api.withinMessageDeadline
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

/**
 * One of the person's agents. It shows the agent, its blocks and what waits while it is on screen; the card the tab showed draws the
 * page until the agent is read.
 */
@AssistedInject
class AgentDetailPresenter(
    @Assisted private val agentId: AgentId,
    @Assisted private val navigator: AgentDetailNavigator,
    // The chats the person picked to add the agent to
    @Assisted private val pickedRooms: Flow<RoomId>,
    private val store: AgentsStore,
    private val addAgentToChat: AddAgentToChat,
    private val matrixClient: MatrixClient,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val pauseWriter: AgentPauseWriter,
    private val ownerDmReinvite: OwnerDmReinvite,
    // Message's deadline is read on it; a test's virtual clock in tests
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : Presenter<AgentDetailState> {
    @AssistedFactory
    fun interface Factory {
        fun create(agentId: AgentId, navigator: AgentDetailNavigator, pickedRooms: Flow<RoomId>): AgentDetailPresenter
    }

    @Composable
    override fun present(): AgentDetailState {
        val coroutineScope = rememberCoroutineScope()
        val agentResource = remember { AgentsResource.Agent(agentId) }
        val blocksResource = remember { AgentsResource.Blocks(agentId) }
        val agent by store.collectShown(agentResource)
        val blocks by store.collectShown(blocksResource)
        val needsAction by store.collectShown(AgentsResource.NeedsAction)
        val spaces by remember { store.read(AgentsResource.Spaces) }.collectAsState()
        val line by store.syncLine.collectAsState()
        val snackbarMessage by snackbarDispatcher.collectSnackbarMessageAsState()

        val card = spaces.valueOrNull()?.card(agentId)
        val page = agent.valueOrNull()
        // Or never was the person's: any app can send a link to an agent's page, which would stay with no name, its rows leading nowhere
        val isGone = (agent as? AgentsRead.Failed)?.error in listOf(AgentsError.NotFound, AgentsError.Forbidden)
        LaunchedEffect(isGone) {
            // The tab must not list it any more
            if (isGone) store.refresh(AgentsResource.Spaces)
        }

        val agentUserId = page?.detail?.userId ?: card?.userId
        // At least one: the page's section never stands empty while it is read (W5 § 4)
        val chats = agentChatsState(matrixClient, agent, card, agentUserId, placeholderRows = { maxOf(it ?: 1, 1) })

        val pendingPauses by pauseWriter.pending.collectAsState()
        val pauseWrite = pendingPauses[agentId]
        var isOpeningChat by remember { mutableStateOf(false) }
        var addToChat by remember { mutableStateOf<AddToChatState>(AddToChatState.Idle) }

        fun openChat() = coroutineScope.launch {
            val userId = agentUserId
            if (isOpeningChat || userId == null) return@launch
            isOpeningChat = true
            try {
                // The server keeps one chat of the person with the agent: never a second one made here. Without it on the device, the
                // platform invites the person back into it, as iOS 1.0.4 does. While a read says the person can't be reached there, it
                // is always asked: another chat with the agent on the device isn't that one (operator, DECISIONS.md 2026-11-30). While
                // it says they can and names that chat, it opens, also over another chat with the agent, and when it doesn't come or
                // was left the platform gives it back (Завжди власний DM, iOS lane P). Without
                // a name, a pending invite from the agent comes before a joined chat: after a re-invite the page reads reachable at
                // once, and the invite not accepted yet is the chat the agent reaches the person in, not another one they are in. All of
                // it under one deadline, as on iOS: past it the person is told the chat couldn't open
                val detail = page?.detail
                val answer = withinMessageDeadline(timeSource) { deadline ->
                    if (detail?.isOwnerDmReachable == false) return@withinMessageDeadline inviteBack(deadline)
                    when (val named = matrixClient.namedOwnerDm(detail, deadline.namedRoomWait)) {
                        is NamedOwnerDm.Open -> named.roomId
                        NamedOwnerDm.NotOnDevice -> inviteBack(deadline)
                        NamedOwnerDm.None -> pendingInviteFrom(userId) ?: matrixClient.findDM(userId).getOrNull() ?: inviteBack(deadline)
                    }
                }
                when (answer) {
                    is WithinDeadline.Done -> answer.value?.let(navigator::openRoom)
                    WithinDeadline.Passed -> snackbarDispatcher.post(SnackbarMessage(SpiralStrings.screen_feed_author_chat_failed))
                }
            } finally {
                isOpeningChat = false
            }
        }

        fun startAddToChat() {
            if (addToChat != AddToChatState.Idle) return
            val filter = store.addToChatFilter(agentId) ?: return
            // The whole list: `allRooms` is every room the device has, never a page of it
            when (filter.offer(matrixClient.roomListService.allRooms.summaries.replayCache.lastOrNull().orEmpty())) {
                AddToChatOffer.Rooms -> navigator.openAddToChatPicker(filter)
                AddToChatOffer.NoneMayInvite -> addToChat = AddToChatState.NoneMayInvite
                AddToChatOffer.None -> addToChat = AddToChatState.NothingToPick
            }
        }

        val currentAgentUserId by rememberUpdatedState(agentUserId)
        LaunchedEffect(Unit) {
            pickedRooms.collect { roomId ->
                val userId = currentAgentUserId ?: return@collect
                addToChat = AddToChatState.InProgress
                addToChat = addAgentToChat(agentId, userId, roomId)
            }
        }

        fun setPaused(isPaused: Boolean) {
            if (page != null) pauseWriter.write(agentId, isPaused)
        }

        fun handleEvent(event: AgentDetailEvent) {
            when (event) {
                is AgentDetailEvent.SetPaused -> setPaused(event.isPaused)
                AgentDetailEvent.Retry -> coroutineScope.launch { store.reread(agentResource) }
                AgentDetailEvent.Message -> openChat()
                AgentDetailEvent.AddToChat -> startAddToChat()
                AgentDetailEvent.ClearAddToChat -> addToChat = AddToChatState.Idle
            }
        }

        return AgentDetailState(
            hero = hero(card, page),
            // Only a read says so: no banner while loading or after a failed read
            isOwnerDmUnreachable = page?.detail?.isOwnerDmReachable == false,
            chats = chats,
            showsCalls = showsCalls(card, page),
            pause = PauseSwitch(
                isOn = pauseWrite ?: page?.detail?.isPaused ?: card?.isPaused ?: false,
                isEnabled = page != null && pauseWrite == null,
            ),
            waiting = needsAction.countSlot { it.waitingFor(agentId) },
            blocked = blocks.countSlot { CountSlot.Count(value = it.items.size, isMore = it.nextCursor != null) },
            addToChat = addToChat,
            isOpeningChat = isOpeningChat,
            isGone = isGone,
            line = line,
            snackbarMessage = snackbarMessage,
            eventSink = ::handleEvent,
        )
    }

    /**
     * The platform invites the person back into their chat with the agent, its room waited for its share of [deadline]; a failure says why, and
     * nothing opens.
     */
    private suspend fun inviteBack(deadline: MessageDeadline): RoomId? =
        when (val back = ownerDmReinvite.reinvite(agentId, deadline, waitsForAnInvite = true)) {
            is OwnerDmReinviteResult.Room -> back.roomId
            is OwnerDmReinviteResult.Failed -> {
                snackbarDispatcher.post(SnackbarMessage(back.messageResId))
                null
            }
        }

    /** A pending direct invite from the agent: its chat, which the person hasn't accepted yet (W5 § 4, G2). */
    private fun pendingInviteFrom(userId: UserId): RoomId? = matrixClient.roomListService.allRooms.summaries.replayCache.lastOrNull().orEmpty()
        .firstOrNull { it.info.currentUserMembership == CurrentUserMembership.INVITED && it.info.isDirect && it.info.inviter?.userId == userId }
        ?.roomId
}

private fun hero(card: AgentCard?, page: AgentPage?): AgentHero? {
    val detail = page?.detail
    return when {
        detail != null -> AgentHero(
            userId = detail.userId,
            name = detail.displayName,
            avatarUrl = detail.avatarUrl,
            isPersonalAssistant = detail.kind == AgentKind.PersonalAssistant,
            status = agentStatus(detail.isPaused, detail.lifecycle),
        )
        card != null -> AgentHero(
            userId = card.userId,
            name = card.displayName,
            avatarUrl = card.avatarUrl,
            isPersonalAssistant = card.kind == AgentKind.PersonalAssistant,
            status = agentStatus(card.isPaused, card.lifecycle),
        )
        else -> null
    }
}

/** Calls are the assistant's, until a read says it has no voice language this build knows. */
private fun showsCalls(card: AgentCard?, page: AgentPage?): Boolean {
    val detail = page?.detail
    val kind = detail?.kind ?: card?.kind ?: AgentKind.PersonalAssistant
    return kind == AgentKind.PersonalAssistant && (detail == null || detail.voiceLanguage != null)
}

private fun NeedsAction.waitingFor(agentId: AgentId) = CountSlot.Count(approvals.count { it.agentId == agentId })

private fun <T> AgentsRead<T>.countSlot(count: (T) -> CountSlot): CountSlot = when (this) {
    AgentsRead.Loading -> CountSlot.Loading
    is AgentsRead.Failed -> CountSlot.Unknown
    is AgentsRead.Loaded -> count(value)
}
