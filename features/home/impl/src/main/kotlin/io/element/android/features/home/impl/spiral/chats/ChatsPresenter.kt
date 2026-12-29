/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.zacsweers.metro.Inject
import io.element.android.features.call.api.CurrentCallService
import io.element.android.features.call.api.isIn
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.roomlist.RoomListContentState
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.features.home.impl.roomlist.RoomListState
import io.element.android.features.invite.api.acceptdecline.AcceptDeclineInviteEvent
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.AssistantInviteCandidate
import io.element.android.libraries.agents.api.AssistantInviteWatch
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.agents.api.rules.AssistantChat
import io.element.android.libraries.agents.api.rules.AssistantInvite
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.fullscreenintent.api.FullScreenIntentPermissionsEvent
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRules
import io.element.android.libraries.matrix.api.spiral.calls.isCallShown
import io.element.android.libraries.matrix.ui.spiral.PeoplePresence
import io.element.android.libraries.push.api.battery.BatteryOptimizationEvent
import io.element.android.libraries.spiralconnection.SyncConnection
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A list that comes from the cache is there sooner, and shows no placeholder. */
internal val placeholderDelay = 300.milliseconds

/** How long the first rows wait for whose an assistant's invite among them is, see [ChatsState.isAwaitingAssistantInvite]. */
internal val assistantInviteWait = 1.seconds

/** The rooms of a list that says it has some are there sooner, see [toChatsContentState]. */
internal val emptinessDelay = 2.seconds

private val presenceDebounce = 300.milliseconds

/** Chats: Element's list, and what Spiral's rows add to it. */
@Inject
class ChatsPresenter(
    private val roomListPresenter: Presenter<RoomListState>,
    private val peoplePresence: PeoplePresence,
    private val client: MatrixClient,
    private val agentsStore: AgentsStore,
    private val assistantInviteWatch: AssistantInviteWatch,
    private val syncConnection: SyncConnection,
    private val callRules: SpiralCallRules,
    private val currentCallService: CurrentCallService,
) : Presenter<ChatsState> {
    @Composable
    override fun present(): ChatsState {
        val roomListState = roomListPresenter.present()
        // The title's «Connecting…», from its first frame: a list opened offline never shows «Chats» first
        val isConnectingNow = remember { syncConnection.isConnectingNow() }
        val isConnecting by remember { syncConnection.isConnecting() }.collectAsState(initial = isConnectingNow)
        val rooms = roomListState.contentState as? RoomListContentState.Rooms
        val visibleRows = remember { MutableStateFlow(IntRange.EMPTY) }
        // The search covers the list
        val listed = if (roomListState.globalSearchState.isSearchActive) null else rooms?.summaries
        val onlinePeople = onlinePeople(listed ?: persistentListOf(), visibleRows)

        var isListShown by remember { mutableStateOf(false) }
        val currentCall by currentCallService.currentCall.collectAsState()
        val baseRows = remember(rooms?.summaries, rooms?.seenRoomInvites, rooms?.showAllActivity, onlinePeople, currentCall) {
            rooms?.toRows(onlinePeople) {
                callRules.isCallShown(it.hasRoomCall, it.callMembers, client.sessionId, isThisDeviceInCall = currentCall.isIn(it.roomId))
            } ?: persistentListOf()
        }
        val assistantInvites = assistantInvites(baseRows.mapNotNull { it.assistantInviteCandidate }.toImmutableList(), isListShown)

        val menuRoomId = (roomListState.contextMenu as? RoomListState.ContextMenu.Shown)?.roomId
        val menuRow = remember(menuRoomId) { AtomicReference<ChatRowState?>(null) }
        baseRows.find { it.roomId == menuRoomId }?.let { menuRow.set(it) }
        val menuOthers = othersOf(menuRow.get())
        val menuRowSeen = menuRow.get()?.let { row ->
            if (menuOthers == null) {
                row
            } else {
                row.copy(readOthers = menuOthers, dmUserId = if (row.summary.isDm) menuOthers.singleOrNull() ?: row.dmUserId else row.dmUserId)
            }
        }
        val ownerships = assistantOwnerships((baseRows.mapNotNull { it.soleAssistant } + listOfNotNull(menuRowSeen?.soleAssistant)).toImmutableSet())
        ReadOwnerWhileMenuShows(menuRowSeen?.soleAssistant, ownerships)

        val rows = remember(baseRows, assistantInvites, ownerships) { baseRows.withAssistants(assistantInvites, ownerships) }

        val isWithoutRooms = roomListState.isListWithoutRooms
        val isPlaceholderDue = hasLasted(roomListState.contentState is RoomListContentState.Skeleton || isWithoutRooms, placeholderDelay)
        val isEmptinessSettled = hasLasted(isWithoutRooms, emptinessDelay)

        var isRecoveryBannerDismissed by remember { mutableStateOf(false) }
        val recoveryState by remember { client.encryptionService.recoveryStateStateFlow }.collectAsState()
        val isRecovering by remember { client.encryptionService.isRecovering }.collectAsState()
        // Not a state, as this composition both writes and reads it
        val shownRecoveryBanner = remember { AtomicReference<ChatsBanner?>(null) }
        val contentWithRecovery = roomListState.toChatsContentState(
            rows = rows,
            isPlaceholderDue = isPlaceholderDue,
            isEmptinessSettled = isEmptinessSettled,
        ).holdingRecoveryBanner(
            shownRecoveryBanner.get().takeUnless { isRecoveryBannerDismissed || recoveryState.saysNoRecoveryBanner },
        )
        // A state that says none ends the kept card whatever the list shows, a list without a place for it too
        if (recoveryState.saysNoRecoveryBanner) {
            shownRecoveryBanner.set(null)
        } else if (contentWithRecovery.hasBannerPlace) {
            shownRecoveryBanner.set(contentWithRecovery.shownBanner?.takeIf { it.isRecovery })
        }
        // The key was given and still does its work: it isn't asked for meanwhile, nor is a reset offered; a failure brings the card back
        val content = if (isRecovering) contentWithRecovery.withoutRecoveryBanner() else contentWithRecovery
        // The first rows wait for whose an assistant's invite among them is, as its card goes on top; a failed read doesn't hold them
        val isInviteRead = rows.any { it.assistantInvite == AssistantInvite.Unconfirmed(isReading = true) }
        val hasInviteReadLasted = hasLasted(isInviteRead, assistantInviteWait)
        val hasFirstRowsSettled = remember { AtomicBoolean(false) }
        val isAwaitingAssistantInvite = !hasFirstRowsSettled.get() && content is ChatsContentState.Rooms && isInviteRead && !hasInviteReadLasted
        if (!content.isWaiting && !isAwaitingAssistantInvite) hasFirstRowsSettled.set(true)
        // Not states, as this composition both writes and reads them.
        // The waiting is for the first load. After it what was shown stays until the list answers, as when the last filter goes.
        val shown = remember { AtomicReference<ChatsContentState?>(null) }
        if (!content.isWaiting) shown.set(content)

        val declineMenuRow = (roomListState.declineInviteMenu as? RoomListState.DeclineInviteMenu.Shown)
            ?.let { menu -> rows.find { it.roomId == menu.roomSummary.roomId } }
        // A sheet opened while Decline was allowed goes once the answer forbids it
        val isDeclineMenuForbidden = declineMenuRow?.offersDecline == false
        LaunchedEffect(isDeclineMenuForbidden) {
            if (isDeclineMenuForbidden) roomListState.eventSink(RoomListEvent.HideDeclineInviteMenu)
        }

        fun handleRoomListEvent(event: RoomListEvent) {
            if (event == RoomListEvent.DismissBanner || event == RoomListEvent.DismissRequestVerificationPrompt) {
                isRecoveryBannerDismissed = true
            }
            val declined = when (event) {
                is RoomListEvent.ShowDeclineInviteMenu -> event.roomSummary.roomId
                is RoomListEvent.DeclineInvite -> event.roomSummary.roomId
                else -> null
            }
            // Asked again when the decline is confirmed, and once more before it leaves the app
            if (declined != null && rows.find { it.roomId == declined }?.offersDecline != true) {
                Timber.w("A decline that the invite doesn't offer goes to the dialog, which says why it isn't done")
                val summary = (event as? RoomListEvent.ShowDeclineInviteMenu)?.roomSummary ?: (event as RoomListEvent.DeclineInvite).roomSummary
                roomListState.acceptDeclineInviteState.eventSink(
                    AcceptDeclineInviteEvent.DeclineInvite(summary.toInviteData(), blockUser = false, shouldConfirm = true)
                )
                return
            }
            roomListState.eventSink(event)
        }

        fun handleEvent(event: ChatsEvent) {
            when (event) {
                is ChatsEvent.VisibleRowsChanged -> {
                    isListShown = true
                    visibleRows.value = event.range
                    roomListState.eventSink(RoomListEvent.UpdateVisibleRange(event.range))
                }
                ChatsEvent.ListHidden -> {
                    isListShown = false
                    visibleRows.value = IntRange.EMPTY
                }
                is ChatsEvent.BannerPrimaryClick -> when (event.banner) {
                    ChatsBanner.SetUpRecovery,
                    ChatsBanner.ConfirmRecoveryKey -> Unit
                    ChatsBanner.FullScreenIntentPermission ->
                        rooms?.fullScreenIntentPermissionsState?.eventSink?.invoke(FullScreenIntentPermissionsEvent.OpenSettings)
                    ChatsBanner.BatteryOptimization ->
                        rooms?.batteryOptimizationState?.eventSink?.invoke(BatteryOptimizationEvent.RequestDisableOptimizations)
                }
                is ChatsEvent.DismissBanner -> when (event.banner) {
                    ChatsBanner.SetUpRecovery,
                    ChatsBanner.ConfirmRecoveryKey -> handleRoomListEvent(RoomListEvent.DismissBanner)
                    ChatsBanner.FullScreenIntentPermission ->
                        rooms?.fullScreenIntentPermissionsState?.eventSink?.invoke(FullScreenIntentPermissionsEvent.Dismiss)
                    ChatsBanner.BatteryOptimization ->
                        rooms?.batteryOptimizationState?.eventSink?.invoke(BatteryOptimizationEvent.Dismiss)
                }
            }
        }

        return ChatsState(
            roomListState = roomListState.copy(eventSink = ::handleRoomListEvent),
            content = shown.get() ?: content,
            menuRow = menuRowSeen?.withAssistants(assistantInvites, ownerships),
            declineMenuWarns = declineMenuRow?.assistantInvite?.declineNeedsWarning == true,
            isRecoveryBannerDismissed = isRecoveryBannerDismissed,
            isConnecting = isConnecting,
            isAwaitingAssistantInvite = isAwaitingAssistantInvite,
            eventSink = ::handleEvent,
        )
    }

    /**
     * Who else is in a chat that has no heroes: the server sends none for a chat with a name of its own, for good, direct or not. Null
     * while it isn't known, and when it can't be read.
     */
    @Composable
    private fun othersOf(row: ChatRowState?): ImmutableList<UserId>? {
        val room = row?.takeIf { it.summary.displayType == RoomSummaryDisplayType.ROOM && it.summary.heroes.isEmpty() }
        val roomId = room?.roomId
        val isDm = room?.summary?.isDm == true
        return produceState<ImmutableList<UserId>?>(initialValue = null, roomId) {
            value = null
            value = roomId?.let { client.getRoom(it)?.use { joined -> AssistantChat.othersOf(joined, isDm)?.toImmutableList() } }
        }.value
    }

    /**
     * Whose each assistant's invite is. It is asked only while the list is on the screen; while it is away the answers already known
     * stay, a failed one too, so the list that comes back from a chat draws the own assistant's card on top in its first frame.
     */
    @Composable
    private fun assistantInvites(candidates: ImmutableList<AssistantInviteCandidate>, isListShown: Boolean): ImmutableMap<RoomId, AssistantInvite> {
        val asked by rememberUpdatedState(if (isListShown) candidates else persistentListOf())
        val isAsking by rememberUpdatedState(isListShown)
        var known by remember { mutableStateOf<ImmutableMap<RoomId, AssistantInvite>>(persistentMapOf()) }
        LaunchedEffect(Unit) {
            assistantInviteWatch.states(snapshotFlow { asked }).collect { answers ->
                // An empty answer is for no candidates: it doesn't replace what is known while some are asked
                if (isAsking && (answers.isNotEmpty() || asked.isEmpty())) known = answers
            }
        }
        return known
    }

    /** Whose each assistant is, as far as the store knows: nothing is read for it but [ReadOwnerWhileMenuShows]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Composable
    private fun assistantOwnerships(assistants: ImmutableSet<UserId>): ImmutableMap<UserId, AgentOwnership> {
        val latestAssistants by rememberUpdatedState(assistants)
        val ownerships by remember {
            snapshotFlow { latestAssistants }
                .distinctUntilChanged()
                .flatMapLatest { ids ->
                    if (ids.isEmpty()) {
                        flowOf(persistentMapOf())
                    } else {
                        combine(ids.map { id -> agentsStore.ownership(id).map { id to it } }) { it.toMap().toImmutableMap() }
                    }
                }
        }.collectAsState(persistentMapOf())
        return ownerships
    }

    /** The row's sheet is where Leave is offered, so whose its assistant is is read while it shows. */
    @Composable
    private fun ReadOwnerWhileMenuShows(assistant: UserId?, ownerships: ImmutableMap<UserId, AgentOwnership>) {
        DisposableEffect(assistant) {
            val shown = assistant?.let { agentsStore.show(AgentsResource.Spaces) }
            if (assistant != null && ownerships[assistant] == AgentOwnership.Unknown(isReading = false)) agentsStore.refresh(AgentsResource.Spaces)
            onDispose { shown?.close() }
        }
    }

    /** Asked only of the people whose rows are on the screen, or on the next one. */
    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    @Composable
    private fun onlinePeople(
        summaries: ImmutableList<RoomListRoomSummary>,
        visibleRows: Flow<IntRange>,
    ): Set<UserId> {
        val latestSummaries by rememberUpdatedState(summaries)
        val online by remember {
            combine(snapshotFlow { latestSummaries }, visibleRows, ::peopleOnScreen)
                .distinctUntilChanged()
                .debounce(presenceDebounce)
                // Nobody on the screen asks for nobody, and what was known stays: the dots are there when the list is back
                .flatMapLatest { if (it.isEmpty()) emptyFlow() else peoplePresence.observe(it) }
                .distinctUntilChanged()
        }.collectAsState(emptySet())
        return online
    }
}

/** The first frames' nothing, or the placeholders: not yet what the list shows. */
internal val ChatsContentState.isWaiting: Boolean
    get() = this is ChatsContentState.WaitingForCache || this is ChatsContentState.Placeholders

/** Whether [isOn] has been true for [duration]. */
@Composable
private fun hasLasted(isOn: Boolean, duration: Duration): Boolean {
    var hasLasted by remember(isOn) { mutableStateOf(false) }
    LaunchedEffect(isOn) {
        if (isOn) {
            delay(duration)
            hasLasted = true
        }
    }
    return hasLasted
}

/** The other sides of the chats with one among the rows of [visibleRows], and as many rows ahead. */
internal fun peopleOnScreen(
    summaries: List<RoomListRoomSummary>,
    visibleRows: IntRange,
): Set<UserId> {
    if (visibleRows.isEmpty()) return emptySet()
    val screen = visibleRows.last - visibleRows.first + 1
    return (visibleRows.first.coerceAtLeast(0)..visibleRows.last + screen)
        .mapNotNull { summaries.getOrNull(it)?.takeIf { room -> room.displayType == RoomSummaryDisplayType.ROOM }?.dmUserId() }
        .toSet()
}

/**
 * What their assistants are to the rows; the person's own assistant's invite goes to the top, the rest stay in the server's order. A
 * candidate the watch hasn't answered yet offers no Decline.
 */
internal fun ImmutableList<ChatRowState>.withAssistants(
    invites: Map<RoomId, AssistantInvite>,
    ownerships: Map<UserId, AgentOwnership>,
): ImmutableList<ChatRowState> = map { it.withAssistants(invites, ownerships) }
    .sortedByDescending { it.isOwnAssistantInvite }
    .toImmutableList()

private fun ChatRowState.withAssistants(invites: Map<RoomId, AssistantInvite>, ownerships: Map<UserId, AgentOwnership>): ChatRowState {
    val invite = when {
        assistantInviteCandidate != null -> invites[roomId] ?: AssistantInvite.Unconfirmed(isReading = true)
        isDirectInviteWithoutSender -> AssistantInvite.Unconfirmed(isReading = false)
        else -> AssistantInvite.None
    }
    val ownership = soleAssistant?.let { ownerships[it] }
    return if (invite == assistantInvite && ownership == assistantOwnership) this else copy(assistantInvite = invite, assistantOwnership = ownership)
}

internal fun RoomListContentState.Rooms.toRows(
    onlinePeople: Set<UserId>,
    isCallShown: (RoomListRoomSummary) -> Boolean,
): ImmutableList<ChatRowState> = summaries
    .map { summary ->
        summary.toChatRowState(
            isInviteSeen = summary.roomId in seenRoomInvites,
            showAllActivity = showAllActivity,
            onlinePeople = onlinePeople,
            isCallShown = isCallShown(summary),
        )
    }
    .toImmutableList()
