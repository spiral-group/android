/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarDuration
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
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.designsystem.utils.snackbar.toSnackbarMessage
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.core.toThreadId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostAgentDm
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.jvm.optionals.getOrNull

/**
 * The two ways into a generation thread from a room (I6 § 2.1, § 2.8; iOS `RoomFlowCoordinator`): «Interactive post» in the composer's
 * «+», and «Change» on the person's own post. The person's agents come from the Agents store: none says so, a failed read says that, and
 * is never «no agents» (B11); one opens the catalogue over this room (I7 § 1.1, as iOS); several are a picker, whose pick opens the
 * thread at once. The thread opens over this room. A start that meets its agent's DM as an invite waits for the person's accept on the
 * DM's page and then goes on into its thread (D11).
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
    private val client: MatrixClient,
    private val afterAccept: SpiralStartsAfterAccept,
) {
    private val pickers = MutableStateFlow<ImmutableList<AgentCard>?>(null)

    /** The agents to pick from, while the picker shows. */
    val picker: StateFlow<ImmutableList<AgentCard>?> = pickers.asStateFlow()

    private val isStarting = MutableStateFlow(false)

    /** A thread's start runs, «Starting chat…» over the room: its people read, up to ten seconds, and its root sent. */
    val starting: StateFlow<Boolean> = isStarting.asStateFlow()

    private var job: Job? = null

    // The room's screens showing now, under `this`: a Retry is offered, and done, only while one of them shows
    private var screens = 0

    // The start waiting for the person's accept of its agent's DM, under `this` ([acceptOf])
    private var awaiting: AwaitingAccept? = null

    /** A start's [job] waiting for an accept; [hasRoomGone]: every screen of the room went since, the DM's page over them. */
    private class AwaitingAccept(val job: Job) {
        var hasRoomGone = false
    }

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
    fun change(post: SpiralPostContent) = launchOnce { startChange(post) }

    private suspend fun startChange(post: SpiralPostContent, isAfterAccept: Boolean = false) {
        val eventId = post.eventId
        val source = post.artifactSource
        if (eventId == null || source == null || post.artifactSha256.isEmpty()) return toast(CommonStrings.error_unknown)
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
            SpiralChangeStart.CodeNotSent -> toast(SpiralStrings.screen_room_interactive_post_code_not_sent)
            SpiralChangeStart.NotNow -> Unit
            is SpiralChangeStart.AcceptInvite -> afterInvite(start.dmRoomId, isAfterAccept) { startChange(post, isAfterAccept = true) }
            is SpiralChangeStart.DmNotGiven -> notGiven(start.messageResId, start.canRetry) { startChange(post) }
            SpiralChangeStart.FileGone -> toast(SpiralStrings.screen_room_interactive_post_file_gone)
            SpiralChangeStart.Failed -> toast(CommonStrings.error_unknown)
        }
    }

    private suspend fun start(
        agent: UserId,
        openers: SpiralThreadOpeners = SpiralThreadOpeners(),
        publishHere: Boolean = false,
        isAfterAccept: Boolean = false,
    ) {
        when (val start = starting { starter.start(agent, room, openers, sheet = prompts) }) {
            is SpiralThreadStart.Opened -> opened(start, publishHere)
            // Only a seed is refused for its size: a template the catalogue offered, past the bound of what a thread carries
            SpiralThreadStart.TooLarge -> toast(SpiralStrings.screen_room_interactive_post_change_too_large)
            // The seed's code didn't go, and so nothing did: the same words as code that didn't follow its root (iOS)
            SpiralThreadStart.CodeNotSent -> toast(SpiralStrings.screen_room_interactive_post_code_not_sent)
            SpiralThreadStart.NotNow -> Unit
            is SpiralThreadStart.AcceptInvite -> afterInvite(start.dmRoomId, isAfterAccept) { start(agent, openers, publishHere, isAfterAccept = true) }
            is SpiralThreadStart.DmNotGiven -> notGiven(start.messageResId, start.canRetry) { start(agent, openers, publishHere) }
            SpiralThreadStart.Failed -> toast(CommonStrings.error_unknown)
        }
    }

    /**
     * The agent's DM is still an invite: it opens over this room, as from Chats, on the assistant's page whose Start is the person's own
     * accept (ADR-0017, W10 § 5.7); Back returns here. Nothing was sent. Once they accept, the same start runs [again], as if they had
     * just asked once more, and goes on into its thread (D11, operator 2026-12-21: «Одразу в потік»), «Starting chat…» on the DM's screen
     * meanwhile. A decline, a leave, this room's screen coming back first, a new start or the room closing drops it, and so does the
     * process going: nothing of it is kept. A start [isAfterAccept] that still meets an invite stops there: opening the page again would
     * wait for an accept already made.
     */
    private suspend fun afterInvite(dmRoomId: RoomId, isAfterAccept: Boolean, again: suspend () -> Unit) {
        if (isAfterAccept) {
            Timber.w("The agent's DM is still an invite after the person accepted it; the post's start stops")
            return toast(CommonStrings.error_unknown)
        }
        homeRoutes.open(HomeRoute.AgentInvite(dmRoomId))
        if (acceptOf(dmRoomId)) {
            afterAccept.startingIn(dmRoomId) { again() }
        } else {
            Timber.i("The agent's DM was declined or left before its accept; the post's start is dropped")
        }
    }

    /**
     * Waits for the person to join [dmRoomId]: `true` once joined, `false` once they declined it or left it. A left room before the invite
     * came is the device's old state of a DM they had left, which the platform's invite has not reached yet, and is waited past.
     */
    private suspend fun acceptOf(dmRoomId: RoomId): Boolean {
        val waiting = AwaitingAccept(currentCoroutineContext().job)
        synchronized(this) {
            waiting.hasRoomGone = screens == 0
            awaiting = waiting
        }
        try {
            var wasInvited = false
            val membership = client.getRoomInfoFlow(dmRoomId).map { it.getOrNull()?.currentUserMembership }.firstOrNull { membership ->
                when (membership) {
                    CurrentUserMembership.INVITED -> {
                        wasInvited = true
                        false
                    }
                    CurrentUserMembership.JOINED -> true
                    CurrentUserMembership.LEFT, CurrentUserMembership.BANNED -> wasInvited
                    else -> false
                }
            }
            return membership == CurrentUserMembership.JOINED
        } finally {
            synchronized(this) { if (awaiting === waiting) awaiting = null }
        }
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

    /** A screen of the room shows, until it closes what this returns; [SpiralPostHosts] counts them as for the room's other lines. */
    fun shown(): AutoCloseable {
        // The room is back before the DM was accepted: the person went another way, and the held start is dropped
        val dropped = synchronized(this) {
            screens++
            awaiting?.takeIf { it.hasRoomGone }?.also { awaiting = null }
        }
        dropped?.let {
            Timber.i("The room came back before its agent's DM was accepted; the post's start is dropped")
            it.job.cancel()
        }
        return AutoCloseable {
            synchronized(this) {
                screens--
                if (screens == 0) awaiting?.hasRoomGone = true
            }
        }
    }

    private fun isShown() = synchronized(this) { screens > 0 }

    /** A second tap while a start is under way does nothing; a start only waiting for its DM's accept gives way to the new one. */
    private fun launchOnce(block: suspend () -> Unit) {
        val waiting = synchronized(this) { awaiting?.also { awaiting = null } }
        if (waiting != null) {
            waiting.job.cancel()
        } else if (job?.isActive == true) {
            return
        }
        job = room.roomCoroutineScope.launch { block() }
    }

    /**
     * The platform didn't give the person their agent's DM back, after they left or deleted it: why, in Message's words, and Retry where a
     * retry can help, which asks again for the same thread. Never the generic error.
     *
     * The snackbar is the app's, so Retry is offered only while a screen of this room shows, and done only while one still does: the
     * snackbar a room's screen shows goes with that screen, but one waiting behind another may come up on the next screen, where a thread
     * started for this room would be out of place. A Retry tapped while another start of this room runs does nothing, as any second tap:
     * a thread's start shows «Starting chat…» and leads to its thread; «Interactive post» reading the person's agents shows nothing while
     * it reads, but the read is the store's and ends in the picker, the catalogue or a toast.
     */
    private fun notGiven(@StringRes resId: Int, canRetry: Boolean, retry: suspend () -> Unit) {
        val text = SpiralSnackbarText.Text(resId)
        val message = if (canRetry && isShown()) {
            text.toSnackbarMessage(SnackbarDuration.Long).copy(actionResId = CommonStrings.action_retry, action = {
                if (isShown()) launchOnce(retry) else Timber.i("Retry of a post's start tapped with no screen of its room shown")
            })
        } else {
            text.toSnackbarMessage()
        }
        snackbarDispatcher.post(message)
    }

    private fun toast(resId: Int) {
        snackbarDispatcher.post(SpiralSnackbarText.Text(resId).toSnackbarMessage())
    }
}
