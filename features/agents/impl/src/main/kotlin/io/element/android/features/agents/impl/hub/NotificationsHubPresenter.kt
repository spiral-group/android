/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.hub

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.agents.impl.approval.ApprovalDecider
import io.element.android.features.agents.impl.blocked.LoadMore
import io.element.android.features.agents.impl.common.ActivityListState
import io.element.android.features.agents.impl.common.ProfileName
import io.element.android.features.agents.impl.common.ProfileNames
import io.element.android.features.agents.impl.common.RoomOnDevice
import io.element.android.features.agents.impl.common.nameOrNull
import io.element.android.features.agents.impl.common.previewText
import io.element.android.features.agents.impl.common.rememberProfileNames
import io.element.android.features.agents.impl.common.rememberRoomsOnDevice
import io.element.android.features.agents.impl.common.roomLabel
import io.element.android.features.agents.impl.common.toActivityListState
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsRepository
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentSpaces
import io.element.android.libraries.agents.api.model.ApprovalId
import io.element.android.libraries.agents.api.model.NeedsAction
import io.element.android.libraries.agents.api.model.NeedsActionItem
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.agents.api.model.VisitorMessage
import io.element.android.libraries.agents.api.model.VisitorMessageKind
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Where the hub goes when its own work decides it. */
interface NotificationsHubNavigator {
    fun openApproval(id: ApprovalId)

    fun openVerification(id: VerificationId)

    /** A chat this device has joined, on Chats. */
    fun openRoom(roomId: RoomId)

    /** The agent's «Talking to people». */
    fun openPeopleSettings(agentId: AgentId)
}

@AssistedInject
class NotificationsHubPresenter(
    @Assisted private val navigator: NotificationsHubNavigator,
    private val store: AgentsStore,
    private val repository: AgentsRepository,
    private val matrixClient: MatrixClient,
    private val profileNames: ProfileNames,
    private val decider: ApprovalDecider,
    private val systemClock: SystemClock,
    private val snackbarDispatcher: SnackbarDispatcher,
) : Presenter<NotificationsHubState> {
    @AssistedFactory
    fun interface Factory {
        fun create(navigator: NotificationsHubNavigator): NotificationsHubPresenter
    }

    /** One presenter per opening of the hub (its node's). */
    private var isSeen = false

    @Composable
    override fun present(): NotificationsHubState {
        val coroutineScope = rememberCoroutineScope()
        val needsAction by store.collectShown(AgentsResource.NeedsAction)
        val activity by store.collectShown(AgentsResource.HubActivity)
        val spaces by store.collectShown(AgentsResource.Spaces)
        val line by store.syncLine.collectAsState()
        val snackbarMessage by snackbarDispatcher.collectSnackbarMessageAsState()
        val rooms = rememberRoomsOnDevice(matrixClient)
        val now by produceState(now()) {
            while (true) {
                delay(CLOCK_TICK)
                value = now()
            }
        }
        var more by remember { mutableStateOf<LoadMore?>(null) }

        // Opening the hub is the seen gesture (W5 § 3); the server's clock says when
        LaunchedEffect(Unit) {
            // Once per opening: the hub comes back into composition from a card pushed over it, and that is no new opening
            if (!isSeen) {
                isSeen = true
                launch {
                    val result = withContext(NonCancellable) { repository.markNotificationsSeen() }
                    if (result is AgentsResult.Failure) Timber.w("Couldn't mark the agents' notifications seen: %s", result.error::class.simpleName)
                }
            }
            store.refresh(AgentsResource.NeedsAction)
        }

        // A decision whose card was left before it was answered, recorded but not delivered: said here, where the person comes back to
        LaunchedEffect(Unit) {
            decider.undelivered.collect { undelivered ->
                if (undelivered.isNotEmpty() && decider.takeUndelivered().isNotEmpty()) {
                    snackbarDispatcher.post(SnackbarMessage(SpiralStrings.screen_approval_detail_send_failed_subtitle))
                }
            }
        }

        val held = needsAction.valueOrNull()
        val names = rememberProfileNames(profileNames, held.counterparts())

        fun loadMore() = coroutineScope.launch {
            if (more == LoadMore.Loading) return@launch
            more = LoadMore.Loading
            more = when (store.loadMore(AgentsResource.HubActivity)) {
                is AgentsResult.Success -> null
                is AgentsResult.Failure -> LoadMore.Failed
            }
        }

        fun openVisitor(message: VisitorMessage) = coroutineScope.launch {
            val room = rooms[message.roomId]
            when {
                room?.isJoined == true && MatrixPatterns.isRoomId(message.roomId) -> navigator.openRoom(RoomId(message.roomId))
                else -> {
                    if (spaces.valueOrNull()?.card(message.agentId) == null) store.reread(AgentsResource.Spaces)
                    if (store.read(AgentsResource.Spaces).value.valueOrNull()?.card(message.agentId) != null) {
                        navigator.openPeopleSettings(message.agentId)
                    } else {
                        snackbarDispatcher.post(SnackbarMessage(CommonStrings.error_unknown))
                    }
                }
            }
        }

        // Gone at once; back only when the server kept it
        fun dismiss(message: VisitorMessage) = coroutineScope.launch {
            store.visitorMessageRemoved(message.id)
            withContext(NonCancellable) {
                val result = repository.dismissVisitorMessage(message.id)
                if (result is AgentsResult.Failure) {
                    Timber.w("Couldn't dismiss a visitor's message: %s", result.error::class.simpleName)
                    store.visitorMessageRestored(message)
                    snackbarDispatcher.post(SnackbarMessage(SpiralStrings.screen_notifications_hub_visitor_dismiss_failed))
                }
            }
        }

        fun handleEvent(event: NotificationsHubEvent) {
            when (event) {
                NotificationsHubEvent.Retry -> coroutineScope.launch {
                    launch { store.reread(AgentsResource.NeedsAction) }
                    launch { store.reread(AgentsResource.HubActivity) }
                }
                NotificationsHubEvent.LoadMore -> loadMore()
                is NotificationsHubEvent.SelectApproval -> navigator.openApproval(event.id)
                is NotificationsHubEvent.SelectVerification -> navigator.openVerification(event.id)
                is NotificationsHubEvent.SelectVisitor -> openVisitor(event.message)
                is NotificationsHubEvent.DismissVisitor -> dismiss(event.message)
            }
        }

        val needsActionState = needsAction.toHubNeedsAction(spaces.valueOrNull(), names, rooms)
        val activityState = activity.toActivityListState(more, spaces.valueOrNull(), rooms, withAgentNames = true)
        val visitors = held?.visitors.orEmpty().map { it.toRow(spaces.valueOrNull(), names) }.toImmutableList()
        return NotificationsHubState(
            needsAction = needsActionState,
            visitors = visitors,
            activity = activityState,
            isEmpty = needsActionState is HubNeedsAction.Rows && needsActionState.items.isEmpty() &&
                visitors.isEmpty() && activityState == ActivityListState.Empty,
            now = now,
            line = line,
            snackbarMessage = snackbarMessage,
            eventSink = ::handleEvent,
        )
    }

    private fun now(): Instant = Instant.fromEpochMilliseconds(systemClock.epochMillis())
}

private val CLOCK_TICK = 30.seconds

/** Whose names the rows show: the cards' counterparts and the visitors. */
private fun NeedsAction?.counterparts(): ImmutableSet<String> {
    if (this == null) return persistentSetOf()
    return buildSet {
        items.forEach { if (it is NeedsActionItem.ApprovalCard) it.approval.context.counterpart?.let(::add) }
        visitors.forEach { add(it.visitorId) }
    }.toImmutableSet()
}

private fun AgentsRead<NeedsAction>.toHubNeedsAction(
    spaces: AgentSpaces?,
    names: Map<String, ProfileName>,
    rooms: Map<String, RoomOnDevice>,
): HubNeedsAction = when (this) {
    AgentsRead.Loading -> HubNeedsAction.Unread
    is AgentsRead.Failed -> HubNeedsAction.Failed
    is AgentsRead.Loaded -> HubNeedsAction.Rows(
        value.items.sortedByDescending { it.createdAt }.map { item ->
            when (item) {
                is NeedsActionItem.ApprovalCard -> {
                    val approval = item.approval
                    val counterpart = approval.context.counterpart
                    NeedsActionRow.Approval(
                        id = approval.id,
                        agentName = spaces?.card(approval.agentId)?.displayName,
                        preview = previewText(approval.draftBody),
                        detail = when {
                            counterpart != null -> ApprovalRowDetail.Person(names[counterpart].nameOrNull() ?: counterpart)
                            else -> roomLabel(approval.targetRoomId, rooms)?.let(ApprovalRowDetail::Room)
                        },
                        createdAt = approval.createdAt,
                    )
                }
                is NeedsActionItem.VerificationRequest -> NeedsActionRow.Verification(
                    id = item.verification.id,
                    requesterId = item.verification.requesterId,
                    deviceId = item.verification.requesterDeviceId,
                    createdAt = item.verification.createdAt,
                )
            }
        }.toImmutableList()
    )
}

private fun VisitorMessage.toRow(spaces: AgentSpaces?, names: Map<String, ProfileName>) = VisitorRow(
    message = this,
    visitorName = names[visitorId].nameOrNull() ?: visitorId,
    text = previewText(body).takeIf { kind != VisitorMessageKind.MissedCall && it.isNotEmpty() },
    agentName = spaces?.card(agentId)?.displayName,
)
