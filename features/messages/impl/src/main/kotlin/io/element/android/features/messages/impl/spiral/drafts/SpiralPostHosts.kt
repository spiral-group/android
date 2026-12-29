/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.zacsweers.metro.Inject
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeRoutes
import io.element.android.features.messages.impl.spiral.ui.SpiralDraftCodeSheet
import io.element.android.features.spiralpost.api.SpiralOpenedThreads
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.utils.snackbar.LocalSnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.asEventId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.ui.utils.a11y.isTalkbackActive
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * What a chat's screens show of interactive posts over themselves (I6, W9 § 3.3): the resolve sheet for our sends and for «Review» on
 * the room's line about refused moves, a draft's «Code», the agent picker of «Interactive post», and the composer's «+» row. One per
 * room, for the room's screen and its threads alike.
 */
@Inject
class SpiralPostHosts(
    val starts: SpiralPostStarts,
    val drafts: SpiralDraftActions,
    private val prompts: SpiralRefusalPrompts,
    private val movesLine: SpiralPostMovesLine,
    private val openedThreads: SpiralOpenedThreads,
    private val homeRoutes: HomeRoutes,
    private val room: BaseRoom,
    private val afterAccept: SpiralStartsAfterAccept,
) {
    init {
        // A room closed before it came back to the front (a notification's room replaced the stack) never goes to its post: a later visit
        // in this process would jump to it out of the blue
        room.roomCoroutineScope.coroutineContext[Job]?.invokeOnCompletion {
            openedThreads.publishedPosts.value[room.roomId]?.let { openedThreads.jumped(room.roomId, it) }
        }
    }

    /**
     * The sheets, over the screen. On the room's own screen, [onShowPost] takes its timeline to a post published into it from a thread
     * opened over it (I6 § 2.6.8), once the room is in front again: Element's own way to an event, as a link to it takes.
     */
    @Composable
    fun Overlays(onShowPost: ((EventId) -> Unit)? = null) {
        if (onShowPost != null) PublishedPostJump(onShowPost)
        val sending by drafts.sending.collectAsState()
        val isStarting by starts.starting.collectAsState()
        // A post's start asked from another chat, held while this DM was an invite, runs now that the person accepted it (D11)
        val roomId = room.roomId
        val isStartingAfterAccept by remember(roomId) { afterAccept.isStartingIn(roomId) }.collectAsState(false)
        val prompt by prompts.prompt.collectAsState()
        SpiralPublishingProgress(isShown = sending.isNotEmpty() && prompt == null)
        SpiralStartingProgress(isShown = (isStarting || isStartingAfterAccept) && sending.isEmpty() && prompt == null)
        SpiralRefusalSheet(prompts)
        ShowsTheRoom()
        val code by drafts.code.collectAsState()
        code?.let { shown -> SpiralDraftCodeSheet(title = shown.title, code = shown.code, onDismiss = drafts::hideCode) }
        val agents by starts.picker.collectAsState()
        agents?.let { SpiralAgentPicker(it, onPick = { agent -> starts.pick(agent.userId) }, onDismiss = starts::dismissPicker) }
        MovesLine()
    }

    /**
     * What the room's catalogue shows of them over itself (I7 § 2.4, § 6): «Starting chat…» while a thread from a template's page starts,
     * and the resolve sheet for a refusal of its Send or of the thread's root, which a screen of the room has to show.
     */
    @Composable
    fun CatalogueOverlays() {
        val isStarting by starts.starting.collectAsState()
        val prompt by prompts.prompt.collectAsState()
        SpiralStartingProgress(isShown = isStarting && prompt == null)
        SpiralRefusalSheet(prompts)
        ShowsTheRoom()
        MovesLine()
    }

    /** What the room's pinned list shows of them: its live posts' moves, refused, have the room's line and its «Review» there too. */
    @Composable
    fun PinnedListOverlays() {
        SpiralRefusalSheet(prompts)
        ShowsTheRoom()
        MovesLine()
    }

    /**
     * The room's line about refused moves, over everything the screen shows, a post open full screen included: the room's own snackbar
     * sits under the viewer, out of sight and out of a screen reader's reach. Above the navigation bar and the keyboard, as the room's.
     */
    @Composable
    private fun MovesLine() {
        CompositionLocalProvider(LocalSnackbarDispatcher provides movesLine.dispatcher) {
            val message by movesLine.dispatcher.collectSnackbarMessageAsState()
            val hostState = rememberSnackbarHostState(message)
            Box(Modifier.fillMaxSize()) {
                SnackbarHost(hostState, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding())
            }
        }
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /**
     * While this screen shows: the room's line about refused moves may go up ([SpiralPostMovesLine]), a start's Retry is offered
     * ([SpiralPostStarts.shown]), and a question still up on the sheet
     * as the last of the room's screens really goes is «not now», as nobody would see it; one never put up was never shown, a failure the
     * person is told ([SpiralRefusalPrompts.screenWent]). A recreation keeps it: the screen comes straight back and shows it
     * again. Theme and rotation recreate nothing here (`MainActivity`'s `configChanges`); a new language, font size or display size does.
     */
    @Composable
    private fun ShowsTheRoom() {
        val activity = LocalActivity.current
        val isTalkbackOn = isTalkbackActive()
        SideEffect { movesLine.isScreenReaderOn = isTalkbackOn }
        DisposableEffect(movesLine, starts, prompts) {
            val shown = movesLine.shown()
            val startsShown = starts.shown()
            prompts.screenCame()
            onDispose {
                val isRecreated = activity?.isChangingConfigurations == true
                // After this frame: a screen of the room taking this one's place (the thread over the room, the pinned list) has come by then,
                // as a frame forgets the screen going before it remembers the one coming. Neither count touches 0 on such a swap
                mainHandler.post {
                    shown.close()
                    startsShown.close()
                    prompts.screenWent(isRecreated)
                }
            }
        }
    }

    @Composable
    private fun PublishedPostJump(onShowPost: (EventId) -> Unit) {
        val roomId = room.roomId
        val post by remember(roomId) { openedThreads.publishedPosts.map { it[roomId] } }.collectAsState(null)
        val latestOnShowPost by rememberUpdatedState(onShowPost)
        LaunchedEffect(post) {
            val postId = post ?: return@LaunchedEffect
            latestOnShowPost(postId)
            openedThreads.jumped(roomId, postId)
        }
    }

    /** «Interactive post» in the composer's «+» (I6 § 2.1, iOS `RoomAttachmentPicker`: after Poll, before «Agents»). */
    @Composable
    fun AttachmentRow(dismiss: () -> Unit, modifier: Modifier = Modifier) {
        ListItem(
            modifier = modifier.clickable {
                dismiss()
                starts.open()
            },
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Extensions())),
            content = { Text(stringResource(SpiralStrings.screen_room_attachment_interactive_post)) },
        )
    }

    /** The requests to close the thread [threadId] once a draft in it was sent, when it was opened over a room (RFC:1822-1833). */
    fun closeRequests(threadId: ThreadId): Flow<Unit> = openedThreads.closeRequestsFor(threadId)

    /**
     * Closes the thread [threadId], opened over a room, after its send: when a post went into that room, the room opens on it in place of
     * the thread and of the room under it, already there as it comes back (I6 § 2.6.8); else [back] returns to the room as it was.
     */
    fun closeThread(threadId: ThreadId, back: () -> Unit) {
        val overRoom = openedThreads.overRoom(threadId.asEventId())
        val post = overRoom?.let { openedThreads.publishedPosts.value[it] }
        if (overRoom == null || post == null) return back()
        openedThreads.jumped(overRoom, post)
        homeRoutes.open(HomeRoute.PublishedPost(threadRoomId = room.roomId, roomId = overRoom, postId = post))
    }

    /** A template from this room's catalogue went in as [postId]: the room goes to it once in front again, as to a thread's post (I7 § 2.4). */
    fun publishedFromCatalogue(postId: EventId) = openedThreads.published(room.roomId, postId)

    /** «Create an agent» on this room's catalogue: the Agents tab's root (I7 § 1.4). */
    fun showAgentsTab() = homeRoutes.open(HomeRoute.AgentsTab)

    /** Whether the composer of [threadId]'s screen offers its «+»: not when opened over a room (I6 § 2.2 step 7). */
    fun attaches(threadId: ThreadId): Boolean = openedThreads.attaches(threadId)

    /** [threadId]'s screen is gone: the room under it says where a post sent from it went, and opened again by hand, it is the DM's. */
    fun threadClosed(threadId: ThreadId) {
        drafts.threadGone(threadId.asEventId())
        openedThreads.closed(threadId.asEventId())
    }
}

/**
 * «Publishing…» over the screen while a draft is sent (I6 § 2.6.2): it blocks, Back included, so leaving the chat can't cut the send short
 * between the post and its thread's marker. Withdrawn while the resolve sheet asks.
 */
@Composable
internal fun SpiralPublishingProgress(isShown: Boolean) {
    if (!isShown) return
    BackHandler {}
    ProgressDialog(text = stringResource(SpiralStrings.screen_room_interactive_draft_publishing))
}

/** «Starting chat…» while a generation thread's start runs (I6 § 2.1): the room's people read, up to ten seconds, and its root sent. */
@Composable
private fun SpiralStartingProgress(isShown: Boolean) {
    if (!isShown) return
    ProgressDialog(text = stringResource(CommonStrings.common_starting_chat))
}

/** The person's agents to build the post (I6 § 2.1 step 5, iOS `AgentPickerScreen`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpiralAgentPicker(agents: ImmutableList<AgentCard>, onPick: (AgentCard) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, scrollable = true) {
        Column {
            Text(
                text = stringResource(SpiralStrings.screen_agent_picker_title),
                style = ElementTheme.typography.fontHeadingSmMedium,
                color = ElementTheme.colors.textPrimary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            agents.forEach { agent ->
                ListItem(
                    modifier = Modifier.clickable { onPick(agent) },
                    content = { Text(agent.displayName) },
                )
            }
        }
    }
}
