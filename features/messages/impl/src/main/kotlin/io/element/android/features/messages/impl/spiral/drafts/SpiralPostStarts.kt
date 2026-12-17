/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeRoutes
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.spiralpost.api.SpiralChangeRequest
import io.element.android.features.spiralpost.api.SpiralChangeStart
import io.element.android.features.spiralpost.api.SpiralOpenedThreads
import io.element.android.features.spiralpost.api.SpiralOpenerNotice
import io.element.android.features.spiralpost.api.SpiralPostThreadStarter
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.features.spiralpost.api.SpiralThreadStart
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.agents.api.personalAgentDms
import io.element.android.libraries.agents.api.personalAgents
import io.element.android.libraries.androidutils.toast.ToastHelper
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.designsystem.utils.snackbar.toSnackbarMessage
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.core.toThreadId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostAgentDm
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The two ways into a generation thread from a room (I6 § 2.1, § 2.8; iOS `RoomFlowCoordinator`): «Interactive post» in the composer's
 * «+», and «Change» on the person's own post. The person's agents come from the Agents store: none says so, a failed read says that, and
 * is never «no agents» (B11); one opens the catalogue over this room (I7 § 1.1, as iOS); several are a picker, whose pick opens the
 * thread at once. The thread opens over this room.
 */
@SingleIn(RoomScope::class)
@Inject
class SpiralPostStarts(
    private val room: BaseRoom,
    private val starter: SpiralPostThreadStarter,
    private val agentsStore: AgentsStore,
    private val openedThreads: SpiralOpenedThreads,
    private val homeRoutes: HomeRoutes,
    private val prompts: SpiralRefusalPrompts,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val catalogueOpens: SpiralCatalogueOpens,
    private val toasts: ToastHelper,
) {
    private val pickers = MutableStateFlow<ImmutableList<AgentCard>?>(null)

    /** The agents to pick from, while the picker shows. */
    val picker: StateFlow<ImmutableList<AgentCard>?> = pickers.asStateFlow()

    private val isStarting = MutableStateFlow(false)

    /** A thread's start runs, «Starting chat…» over the room: its people read, up to ten seconds, and its root sent. */
    val starting: StateFlow<Boolean> = isStarting.asStateFlow()

    private var job: Job? = null

    /** «Interactive post»: a second tap while one is under way does nothing. */
    fun open() = launchOnce {
        val agents = personalAgents().getOrElse { return@launchOnce toast(SpiralStrings.screen_room_interactive_post_agents_failure) }
        when (agents.size) {
            0 -> toast(SpiralStrings.screen_room_interactive_post_no_agents)
            1 -> catalogueOpens.open()
            else -> pickers.value = agents.toImmutableList()
        }
    }

    fun pick(agent: UserId) {
        pickers.value = null
        launchOnce { start(agent) }
    }

    fun dismissPicker() {
        pickers.value = null
    }

    /**
     * «Change with the agent», «Fill in with the agent» or «Describe a new one» on this room's catalogue (I7 § 1.4, § 6): a thread with
     * [agent] opening with [openers], over this room, whose post goes into this room (iOS `presentInteractivePostThread`).
     */
    fun fromCatalogue(agent: UserId, openers: SpiralThreadOpeners) = launchOnce { start(agent, openers, publishHere = true) }

    /** «Change» on [post], the person's own and on the server. */
    fun change(post: SpiralPostContent) = launchOnce {
        val eventId = post.eventId
        val source = post.artifactSource
        if (eventId == null || source == null || post.artifactSha256.isEmpty()) return@launchOnce toast(CommonStrings.error_unknown)
        val request = SpiralChangeRequest(eventId = eventId, title = post.title, sha256 = post.artifactSha256, source = source)
        val start = starting {
            starter.change(
                request,
                room,
                personalAgents = { personalAgents().map { cards -> cards.map { it.userId } } },
                agentDms = ::agentDms,
                sheet = prompts,
            )
        }
        when (start) {
            is SpiralChangeStart.Opened -> opened(start.start)
            SpiralChangeStart.NoOrigin -> toast(SpiralStrings.screen_room_interactive_post_no_origin)
            SpiralChangeStart.TooLarge -> toast(SpiralStrings.screen_room_interactive_post_change_too_large)
            SpiralChangeStart.NotNow -> Unit
            is SpiralChangeStart.AcceptInvite -> openInvite(start.dmRoomId)
            is SpiralChangeStart.DmNotGiven -> toast(start.messageResId)
            SpiralChangeStart.Failed -> toast(CommonStrings.error_unknown)
        }
    }

    private suspend fun start(agent: UserId, openers: SpiralThreadOpeners = SpiralThreadOpeners(), publishHere: Boolean = false) {
        when (val start = starting { starter.start(agent, room, openers, sheet = prompts) }) {
            is SpiralThreadStart.Opened -> opened(start, publishHere)
            // Only a seed is refused for its size: a template the catalogue offered, past the bound of what a thread carries
            SpiralThreadStart.TooLarge -> toast(SpiralStrings.screen_room_interactive_post_change_too_large)
            SpiralThreadStart.NotNow -> Unit
            is SpiralThreadStart.AcceptInvite -> openInvite(start.dmRoomId)
            is SpiralThreadStart.DmNotGiven -> toast(start.messageResId)
            SpiralThreadStart.Failed -> toast(CommonStrings.error_unknown)
        }
    }

    /**
     * The agent's DM is still an invite: it opens over this room, as from Chats, on the assistant's page whose Start is the person's own
     * accept (ADR-0017, W10 § 5.7); Back returns here. Nothing was sent and nothing starts by itself afterwards, so the person is told to
     * make the post again once they accept, in iOS's words (1.0.4, operator-approved). That is a system toast, drawn over the page as iOS's
     * toast is: the page has no snackbar of its own, and this room's screen took a snackbar as the page opened over it and dropped it unseen.
     */
    private fun openInvite(dmRoomId: RoomId) {
        homeRoutes.open(HomeRoute.AgentInvite(dmRoomId))
        toasts.show(SpiralStrings.screen_room_interactive_post_accept_invite_first)
    }

    private fun opened(start: SpiralThreadStart.Opened, publishHere: Boolean = false) {
        when (start.notice) {
            SpiralOpenerNotice.CodeNotSent -> toast(SpiralStrings.screen_room_interactive_post_code_not_sent)
            SpiralOpenerNotice.DescriptionNotSent -> toast(SpiralStrings.screen_room_interactive_post_description_not_sent)
            null -> Unit
        }
        openedThreads.opened(start.threadRoot, room.roomId, publishRoomId = room.roomId.takeIf { publishHere })
        homeRoutes.open(HomeRoute.Thread(start.dmRoomId, start.threadRoot.toThreadId(), overRoomId = room.roomId))
    }

    /** The person's own agents (the shared rule, `AgentsStore.personalAgents`); a failure is told, never «no agents». */
    private suspend fun personalAgents(): Result<List<AgentCard>> = agentsStore.personalAgents()

    /** Each of the person's own agents with the DM its read model names (`AgentsStore.personalAgentDms`), for a post origin's check. */
    private suspend fun agentDms(): Result<List<SpiralPostAgentDm>> = agentsStore.personalAgentDms().map { dms ->
        dms.map { SpiralPostAgentDm(agentUserId = it.agent.userId.value, ownerDmRoomId = it.dmRoomId.value) }
    }

    private suspend fun <T> starting(block: suspend () -> T): T {
        isStarting.value = true
        return try {
            block()
        } finally {
            isStarting.value = false
        }
    }

    private fun launchOnce(block: suspend () -> Unit) {
        if (job?.isActive == true) return
        job = room.roomCoroutineScope.launch { block() }
    }

    private fun toast(resId: Int) {
        snackbarDispatcher.post(SpiralSnackbarText.Text(resId).toSnackbarMessage())
    }
}
