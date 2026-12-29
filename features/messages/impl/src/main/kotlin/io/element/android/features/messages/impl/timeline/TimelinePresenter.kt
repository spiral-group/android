/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.timeline

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.location.api.live.ActiveLiveLocationShareManager
import io.element.android.features.messages.impl.MessagesNavigator
import io.element.android.features.messages.impl.R
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailureEvent
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailureState
import io.element.android.features.messages.impl.spiral.polls.shownIn
import io.element.android.features.messages.impl.spiral.rows.throttleLatest
import io.element.android.features.messages.impl.spiral.seen.TimelineSeenController
import io.element.android.features.messages.impl.spiral.sendfailure.namesNoOne
import io.element.android.features.messages.impl.spiral.sendfailure.spiralPendingSend
import io.element.android.features.messages.impl.spiral.ui.SpiralReadProgress
import io.element.android.features.messages.impl.timeline.components.MessageShieldData
import io.element.android.features.messages.impl.timeline.factories.TimelineItemsFactory
import io.element.android.features.messages.impl.timeline.factories.TimelineItemsFactoryConfig
import io.element.android.features.messages.impl.timeline.model.NewEventState
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemReadMarkerModel
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemTypingNotificationModel
import io.element.android.features.messages.impl.timeline.protection.TimelineProtectionEvent
import io.element.android.features.messages.impl.timeline.protection.TimelineProtectionState
import io.element.android.features.messages.impl.timeline.sendfailure.SendFailureDialogState
import io.element.android.features.messages.impl.typing.TypingNotificationState
import io.element.android.features.messages.impl.userEventPermissionsAsState
import io.element.android.features.messages.impl.voicemessages.timeline.RedactedVoiceMessageManager
import io.element.android.features.poll.api.spiral.SpiralPollSends
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.libraries.androidutils.clipboard.ClipboardHelper
import io.element.android.libraries.androidutils.toast.ToastHelper
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.featureflag.api.FeatureFlags
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.asEventId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomLeaveWork
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.matrix.api.timeline.ReceiptType
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.api.timeline.item.event.TimelineItemEventOrigin
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import io.element.android.libraries.preferences.api.store.MessageTextSize
import io.element.android.libraries.preferences.api.store.SessionPreferencesStore
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.services.analytics.api.AnalyticsLongRunningTransaction.DisplayFirstTimelineItems
import io.element.android.services.analytics.api.AnalyticsLongRunningTransaction.NotificationToMessage
import io.element.android.services.analytics.api.AnalyticsLongRunningTransaction.OpenRoom
import io.element.android.services.analytics.api.AnalyticsService
import io.element.android.services.analytics.api.finishLongRunningTransaction
import io.element.android.services.analyticsproviders.api.AnalyticsUserData
import io.element.android.services.appnavstate.api.AppForegroundStateService
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds

const val FOCUS_ON_PINNED_EVENT_DEBOUNCE_DURATION_IN_MILLIS = 200L

@AssistedInject
class TimelinePresenter(
    timelineItemsFactoryCreator: TimelineItemsFactory.Creator,
    private val room: JoinedRoom,
    private val dispatchers: CoroutineDispatchers,
    @SessionCoroutineScope
    private val sessionCoroutineScope: CoroutineScope,
    @Assisted private val navigator: MessagesNavigator,
    private val redactedVoiceMessageManager: RedactedVoiceMessageManager,
    private val spiralPollSends: SpiralPollSends, // AGENT-PLATFORM (1.0.5): a vote and an end, sent directly
    private val sessionPreferencesStore: SessionPreferencesStore,
    @Assisted private val timelineController: TimelineController,
    private val timelineItemIndexer: TimelineItemIndexer = TimelineItemIndexer(),
    private val resolveVerifiedUserSendFailurePresenter: Presenter<ResolveVerifiedUserSendFailureState>,
    private val typingNotificationPresenter: Presenter<TypingNotificationState>,
    private val roomCallStatePresenter: Presenter<RoomCallState>,
    private val featureFlagService: FeatureFlagService,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val analyticsService: AnalyticsService,
    private val liveLocationShareManager: ActiveLiveLocationShareManager,
    private val timelineProtectionPresenter: Presenter<TimelineProtectionState>,
    private val clipboardHelper: ClipboardHelper,
    private val toastHelper: ToastHelper,
    // AGENT-PLATFORM: what "New" and the receipts need (W3 § 3)
    appForegroundStateService: AppForegroundStateService,
    roomLeaveWork: RoomLeaveWork,
    systemClock: SystemClock,
    private val appPreferencesStore: AppPreferencesStore,
) : Presenter<TimelineState> {
    private val tag = "TimelinePresenter"

    @AssistedFactory
    interface Factory {
        fun create(
            timelineController: TimelineController,
            navigator: MessagesNavigator
        ): TimelinePresenter
    }
    private val timelineItemsFactory: TimelineItemsFactory = timelineItemsFactoryCreator.create(
        config = TimelineItemsFactoryConfig(
            computeReadReceipts = false, // AGENT-PLATFORM: no readers' avatars in rows; ticks and Seen by come from the read progress (W3 § 4)
            computeReactions = true,
            isDm = room.info().isDm, // AGENT-PLATFORM: the first build already hides what a DM hides
        )
    )
    private var timelineItems by mutableStateOf<ImmutableList<TimelineItem>>(persistentListOf())

    /** AGENT-PLATFORM: "New", the receipts and the opening of the room's live timeline, for as long as the chat's node lives (W3 § 3). */
    val seen = TimelineSeenController(
        room = room,
        timelineController = timelineController,
        sessionPreferencesStore = sessionPreferencesStore,
        foreground = appForegroundStateService,
        roomLeaveWork = roomLeaveWork,
        clock = systemClock,
        sessionCoroutineScope = sessionCoroutineScope,
        repass = { timelineItemsFactory.repass() },
    ).also { timelineItemsFactory.seenPass = it }

    private var timelineItemsStructureVersion by mutableIntStateOf(0)

    // AGENT-PLATFORM: whether [timelineItems] are a detached timeline's, set together with them
    private var areItemsDetached by mutableStateOf(false)

    private val focusRequestState: MutableState<FocusRequestState> = mutableStateOf(FocusRequestState.None)

    /**
     * Selection is held by the presenter instance, and not by the composition, so that it survives
     * this timeline being stashed while another screen (i.e. the forward screen) is on top of it.
     */
    private val selectionState: MutableState<SelectionState> = mutableStateOf(SelectionState.Disabled)

    /**
     * Exit the selection mode. Can be called from outside the composition, see [TimelineSelectionOwner].
     */
    fun exitSelectionMode() {
        selectionState.value = SelectionState.Disabled
    }

    @OptIn(ExperimentalCoroutinesApi::class) // AGENT-PLATFORM: flatMapLatest
    @Composable
    override fun present(): TimelineState {
        LaunchedEffect(Unit) {
            val parent = analyticsService.getLongRunningTransaction(OpenRoom)
            analyticsService.startLongRunningTransaction(DisplayFirstTimelineItems, parent)
        }

        val localScope = rememberCoroutineScope()

        val timelineMode = remember { timelineController.mainTimelineMode() }

        val lastReadReceiptId = rememberSaveable { mutableStateOf<EventId?>(null) }

        val roomInfo by room.roomInfoFlow.collectAsState()
        // The fully-read marker is room-wide, so read it from the live timeline whatever the main timeline mode is.
        val roomFullyReadEventId by remember { room.liveTimeline.fullyReadEventIdFlow }.collectAsState(initial = null)

        val prevMostRecentItemId = rememberSaveable { mutableStateOf<UniqueId?>(null) }

        val newEventState = remember { mutableStateOf<NewEventState>(NewEventState.None) }
        val messageShieldDialogData: MutableState<MessageShieldData?> = remember { mutableStateOf(null) }
        var sendFailureDialogState by remember { mutableStateOf<SendFailureDialogState>(SendFailureDialogState.Hidden) }

        val resolveVerifiedUserSendFailureState = resolveVerifiedUserSendFailurePresenter.present()
        val isLive by remember {
            timelineController.isLive()
        }.collectAsState(initial = true)

        val displayThreadSummaries by produceState(false) {
            value = featureFlagService.isFeatureEnabled(FeatureFlags.Threads)
        }
        val displayJumpToUnread by produceState(false) {
            value = featureFlagService.isFeatureEnabled(FeatureFlags.JumpToUnread)
        }
        val useNewTimelineEventRenderer by produceState(false) {
            value = featureFlagService.isFeatureEnabled(FeatureFlags.NewTimelineEventRenderer)
        }
        val timelineFontScale by remember {
            appPreferencesStore.getMessageTextSizeFlow().map { MessageTextSize.scaleOf(it) }
        }.collectAsState(initial = 1f)

        val areTimelineAnimationsEnabled by remember { featureFlagService.isFeatureEnabledFlow(FeatureFlags.TimelineAnimations) }.collectAsState(false)

        val timelineProtectionState = timelineProtectionPresenter.present()
        val seenState by seen.state.collectAsState() // AGENT-PLATFORM

        fun handleEvent(event: TimelineEvent) {
            when (event) {
                is TimelineEvent.LoadMore -> {
                    // AGENT-PLATFORM: the opening loads its own pages
                    if (event.direction == Timeline.PaginationDirection.BACKWARDS && seen.holdsBackPagination()) return
                    if (event.direction == Timeline.PaginationDirection.FORWARDS) {
                        if (timelineMode is Timeline.Mode.Thread) {
                            // Do not paginate forwards in thread mode, as it's not supported
                            return
                        }
                        if (focusRequestState.value.isPending()) {
                            return
                        }
                    }
                    localScope.launch {
                        timelineController.paginate(direction = event.direction)
                    }
                }
                is TimelineEvent.OnScrollFinished -> {
                    if (isLive) {
                        if (event.firstIndex == 0) {
                            newEventState.value = NewEventState.None
                        }
                        // AGENT-PLATFORM: the room's live timeline sends what was seen (VisibleRows); a thread keeps upstream's receipts
                        if (seen.isTracking) return
                        Timber.tag(tag).d("## sendReadReceiptIfNeeded firstVisibleIndex: ${event.firstIndex}")
                        sessionCoroutineScope.launch {
                            val sendPublicReadReceipts = sessionPreferencesStore.isSendPublicReadReceiptsEnabled().first()
                            sendReadReceiptIfNeeded(
                                firstVisibleIndex = event.firstIndex,
                                timelineItems = timelineItems,
                                lastReadReceiptId = lastReadReceiptId,
                                readReceiptType = if (sendPublicReadReceipts) ReceiptType.READ else ReceiptType.READ_PRIVATE,
                            )
                        }
                    } else {
                        newEventState.value = NewEventState.None
                    }
                }
                // AGENT-PLATFORM (1.0.5): shown at once, one at a time per poll; a failure takes the choice back and says so
                is TimelineEvent.SendPollResponse -> sessionCoroutineScope.launch {
                    spiralPollSends.vote(pollStartId = event.pollStartId, answerIds = event.answerIds)
                }
                // AGENT-PLATFORM (1.0.5): the button's and the menu's, one at a time
                is TimelineEvent.EndPoll -> sessionCoroutineScope.launch {
                    spiralPollSends.end(pollStartId = event.pollStartId)
                }
                is TimelineEvent.EditPoll -> {
                    navigator.navigateToEditPoll(event.pollStartId)
                }
                is TimelineEvent.StopLiveLocationShare -> sessionCoroutineScope.launch {
                    liveLocationShareManager.stopShare(room.roomId)
                }
                is TimelineEvent.FocusOnEvent -> room.roomCoroutineScope.launch {
                    focusRequestState.value = FocusRequestState.Requested(event.eventId, event.debounce)
                    seen.onFocusRequested(event.eventId) // AGENT-PLATFORM: a link or a push comes before the first unread
                    delay(event.debounce)
                    Timber.tag(tag).d("Started focus on ${event.eventId}")
                    focusOnEvent(event.eventId, focusRequestState)
                }.start()
                is TimelineEvent.OnFocusEventRender -> {
                    seen.onFocusFound() // AGENT-PLATFORM
                    // If there was a pending 'notification tap opens timeline' transaction, finish it now we're focused in the required event
                    analyticsService.finishLongRunningTransaction(NotificationToMessage)

                    focusRequestState.value = focusRequestState.value.onFocusEventRender()
                }
                is TimelineEvent.ClearFocusRequestState -> {
                    seen.onFocusCleared() // AGENT-PLATFORM: a focus that is gone holds no receipts back
                    focusRequestState.value = FocusRequestState.None
                }
                is TimelineEvent.JumpToLive -> {
                    seen.onFocusCleared() // AGENT-PLATFORM
                    timelineController.focusOnLive()
                }
                // AGENT-PLATFORM: what the screen tells "New" (W3 § 3)
                is TimelineEvent.OnVisibleRows -> seen.onVisible(event.rows)
                is TimelineEvent.OnAtEnd -> seen.onAtEnd(event.isAtEnd)
                is TimelineEvent.OnOpeningPlaced -> seen.onOpeningPlaced(event.isAwayFromEnd)
                TimelineEvent.OnPersonScrolled -> seen.onMoved()
                is TimelineEvent.EnterSelectionMode -> {
                    selectionState.value = SelectionState.Active(event.action, persistentSetOf(event.eventId))
                }
                is TimelineEvent.ToggleSelection -> {
                    val current = selectionState.value as? SelectionState.Active ?: return
                    val selected = current.selectedEventIds
                    selectionState.value = when {
                        // Deselecting the last event does not exit selection mode: it is only left explicitly, as on iOS.
                        event.eventId in selected -> current.deselect(setOf(event.eventId))
                        selected.size >= MAX_SELECTION_COUNT -> {
                            snackbarDispatcher.post(SnackbarMessage(R.string.screen_room_maximum_messages_selected))
                            current
                        }
                        else -> current.copy(selectedEventIds = (selected + event.eventId).toImmutableSet())
                    }
                }
                is TimelineEvent.ExitSelectionMode -> {
                    exitSelectionMode()
                }
                TimelineEvent.HideShieldDialog -> messageShieldDialogData.value = null
                is TimelineEvent.ShowShieldDialog -> messageShieldDialogData.value = event.messageShieldData
                is TimelineEvent.ShowSendFailureDialog -> {
                    val (_, sendStateFailure) = event.event.pendingSend() ?: return
                    if (sendStateFailure !is LocalEventSendState.Failed) return

                    when (sendStateFailure) {
                        // AGENT-PLATFORM (1.0.5): Element's sheet can't be put up for a refusal that names no one: the plain dialog, with
                        // its Retry and Remove
                        is LocalEventSendState.Failed.VerifiedUser if sendStateFailure.namesNoOne() -> {
                            sendFailureDialogState = SendFailureDialogState.Show(
                                event = event.event,
                                sendFailureType = SendFailureDialogState.SendFailureType.Unknown,
                            )
                        }
                        is LocalEventSendState.Failed.VerifiedUser -> {
                            // defer to the resolveVerifiedUserSendFailureState to handle this case,
                            // as it will show a dialog with the right information
                            // AGENT-PLATFORM (1.0.5): with what this timeline sends again or drops, for an edit, removal or reaction
                            resolveVerifiedUserSendFailureState.eventSink(
                                ResolveVerifiedUserSendFailureEvent.ComputeForMessage(event.event, event.event.pendingSendOnThisTimeline())
                            )
                        }
                        is LocalEventSendState.Failed.InvalidMimeType -> {
                            sendFailureDialogState = SendFailureDialogState.Show(
                                event = event.event,
                                sendFailureType = SendFailureDialogState.SendFailureType.InvalidMimeType(sendStateFailure.mimeType),
                            )
                        }
                        is LocalEventSendState.Failed.MissingMediaContent -> {
                            sendFailureDialogState = SendFailureDialogState.Show(
                                event = event.event,
                                sendFailureType = SendFailureDialogState.SendFailureType.MissingMediaContent,
                            )
                        }
                        is LocalEventSendState.Failed.SendingFromUnverifiedDevice -> {
                            sendFailureDialogState = SendFailureDialogState.Show(
                                event = event.event,
                                sendFailureType = SendFailureDialogState.SendFailureType.SendingFromUnverifiedDevice,
                            )
                        }
                        is LocalEventSendState.Failed.Unknown -> {
                            sendFailureDialogState = SendFailureDialogState.Show(
                                event = event.event,
                                sendFailureType = if (sendStateFailure.error.isNotBlank()) {
                                    SendFailureDialogState.SendFailureType.Error(sendStateFailure.error)
                                } else {
                                    SendFailureDialogState.SendFailureType.Unknown
                                }
                            )
                        }
                    }
                }
                is TimelineEvent.HideSendFailureDialog -> {
                    sendFailureDialogState = SendFailureDialogState.Hidden
                }
                is TimelineEvent.ComputeVerifiedUserSendFailure -> {
                    resolveVerifiedUserSendFailureState.eventSink(
                        // AGENT-PLATFORM (1.0.5): as the mark's
                        ResolveVerifiedUserSendFailureEvent.ComputeForMessage(event.event, event.event.pendingSendOnThisTimeline())
                    )
                }
                is TimelineEvent.NavigateToPredecessorOrSuccessorRoom -> {
                    // Navigate to the predecessor or successor room
                    val serverNames = calculateServerNamesForRoom(room)
                    navigator.navigateToRoom(event.roomId, null, serverNames)
                }
                is TimelineEvent.OpenThread -> {
                    navigator.navigateToThread(
                        threadRootId = event.threadRootEventId,
                        focusedEventId = event.focusedEvent,
                    )
                }
                is TimelineEvent.ValidateMedia -> {
                    timelineProtectionState.eventSink(TimelineProtectionEvent.ValidateContent(event.mediaSources, event.validationState))
                }
                is TimelineEvent.CopyToClipboard -> {
                    clipboardHelper.copyPlainText(event.text) {
                        toastHelper.show(CommonStrings.common_copied_to_clipboard)
                    }
                }
            }
        }

        LaunchedEffect(Unit) {
            timelineItemsFactory.rows // AGENT-PLATFORM: with whose they are
                .map { rows -> rows to timelineItemIndexer.process(rows.items) }
                .flowOn(dispatchers.computation)
                // AGENT-PLATFORM: the rows with whose they are
                .onEach { (rows, newStructureVersion) ->
                    timelineItems = rows.items // AGENT-PLATFORM
                    areItemsDetached = !rows.isLive && timelineMode == Timeline.Mode.Live // AGENT-PLATFORM: a thread's own aren't live either
                    timelineItemsStructureVersion = newStructureVersion
                    analyticsService.run {
                        finishLongRunningTransaction(DisplayFirstTimelineItems)
                        finishLongRunningTransaction(OpenRoom)
                    }
                }
                .launchIn(this)

            // Drop the selected events which the action cannot be applied to anymore, for instance because the message has been deleted.
            timelineItemsFactory.timelineItems
                .map { items -> selectionState.value.eventIdsToDeselect(items) }
                .filter { eventIdsToDeselect -> eventIdsToDeselect.isNotEmpty() }
                .flowOn(dispatchers.computation)
                .onEach { eventIdsToDeselect -> selectionState.value = selectionState.value.deselect(eventIdsToDeselect) }
                .launchIn(this)

            // AGENT-PLATFORM: with whether the items are the live timeline's, for "New"
            timelineController.activeTimelineFlow()
                .flatMapLatest { timeline -> timeline.timelineItems.map { it to (timeline.mode == Timeline.Mode.Live) } }
                .throttleLatest(REBUILD_WINDOW) // AGENT-PLATFORM: a burst of SDK updates lands together (W3 § 2.2)
                .onEach { (items, isLiveItems) ->
                    val parent = analyticsService.getLongRunningTransaction(DisplayFirstTimelineItems)
                    val transaction = parent?.startChild("timelineItemsFactory.replaceWith", "Processing timeline items")
                    transaction?.putExtraData(AnalyticsUserData.TIMELINE_ITEM_COUNT, items.count().toString())
                    timelineItemsFactory.replaceWith(timelineItems = items, isLive = isLiveItems) // AGENT-PLATFORM
                    transaction?.finish()
                }
                .onEach { (items, _) -> redactedVoiceMessageManager.onEachMatrixTimelineItem(items) } // AGENT-PLATFORM
                .flowOn(dispatchers.computation)
                .launchIn(this)

            // AGENT-PLATFORM: what the rows pass hides depends on whether the room is a DM, which may change under built rows
            room.roomInfoFlow
                .map { it.isDm }
                .distinctUntilChanged()
                .onEach { timelineItemsFactory.setIsDm(it) }
                .launchIn(this)
            // AGENT-PLATFORM: whose receipt an agent's doesn't stand for (W3 § 4)
            room.roomInfoFlow
                .map { info -> info.heroes.singleOrNull()?.userId?.value?.takeIf { info.isDm } }
                .distinctUntilChanged()
                .onEach { timelineItemsFactory.setDmUserId(it) }
                .launchIn(this)
            // AGENT-PLATFORM: an agent's «Not translated» marker counts only while it is a joined member (skipped-translation-marker.md § 5)
            room.membersStateFlow
                .map { state ->
                    // Only our agents' count: a set of them, not the whole room
                    state.roomMembers()
                        ?.filter { it.membership == RoomMembershipState.JOIN && SpiralAgentId.isLocalAgent(it.userId.value, room.sessionId.value) }
                        ?.mapTo(HashSet()) { it.userId.value }
                }
                .distinctUntilChanged()
                .onEach { timelineItemsFactory.setJoinedMembers(it) }
                .launchIn(this)
            // AGENT-PLATFORM: members load on demand; a marker is worth it, once, from the cache first
            timelineItemsFactory.hasSkipMarkers
                .filter { it }
                .take(1)
                .onEach { if (room.membersStateFlow.value is RoomMembersState.Unknown) room.updateMembers() }
                .launchIn(this)
        }

        LaunchedEffect(timelineItems.size) {
            computeNewItemState(timelineItems, prevMostRecentItemId, newEventState)
        }

        // Keyed on [timelineItemsStructureVersion] (not just .size) so we re-scan when the read marker
        // advances in place — the SDK swaps the marker virtual item to a new position without
        // changing the list length, e.g. when [markRoomAsFullyRead] is sent while at the bottom
        // of the room.
        //
        // The state has three shapes:
        //  - InWindow: the SDK has materialised a virtual ReadMarker item in the loaded window;
        //    tapping the FAB smoothly scrolls to its index.
        //  - OutOfWindow: the marker event is older than the loaded window, so the SDK gives us
        //    only the event id via Timeline.fullyReadEventIdFlow; tapping triggers a focused-event
        //    load via the existing TimelineEvent.FocusOnEvent path.
        //  - Hidden: feature flag off, no marker, caught-up (marker loaded but no virtual item),
        //    or initial load (no items yet).
        val jumpToUnread = remember { mutableStateOf<JumpToUnreadState>(JumpToUnreadState.Hidden) }
        LaunchedEffect(
            timelineItemsStructureVersion,
            displayJumpToUnread,
            roomFullyReadEventId,
            roomInfo.numUnreadMessages,
        ) {
            // AGENT-PLATFORM: no Mark all as read, so nothing suppresses it (W3 § 3.6)
            if (!displayJumpToUnread) {
                jumpToUnread.value = JumpToUnreadState.Hidden
                return@LaunchedEffect
            }
            val items = timelineItems
            val fullyReadEventId = roomFullyReadEventId
            val hasUnreadMessages = roomInfo.numUnreadMessages > 0
            val markerIndex = withContext(dispatchers.computation) {
                items.indexOfFirst {
                    (it as? TimelineItem.Virtual)?.model is TimelineItemReadMarkerModel
                }
            }
            jumpToUnread.value = when {
                markerIndex >= 0 -> JumpToUnreadState.InWindow(markerIndex)
                // Out-of-window only when there is genuinely unread *displayable* content
                // (numUnreadMessages counts "interesting" messages, never state/hidden events) AND
                // the marker event isn't merely an in-window item we don't render. isKnown is the
                // cheap display-index check; isEventLoaded falls back to the SDK to tell
                // "in window but not displayed" apart from "genuinely out of window".
                fullyReadEventId != null &&
                    hasUnreadMessages &&
                    items.isNotEmpty() &&
                    !timelineItemIndexer.isKnown(fullyReadEventId) &&
                    !timelineController.activeTimelineFlow().value.isEventLoaded(fullyReadEventId) ->
                    JumpToUnreadState.OutOfWindow(fullyReadEventId)
                else -> JumpToUnreadState.Hidden
            }
        }

        // Keyed on [timelineItemsStructureVersion] (not just .size) so we re-resolve the index when a focused
        // timeline loads with the same item count as the window it replaced — e.g. jumping to an
        // out-of-window read marker in a busy room, where both windows fill to the same page size.
        // With .size as the key the effect wouldn't re-run, the focused event's index would stay
        // unresolved, and the scroll would never fire until a second tap.
        LaunchedEffect(timelineItemsStructureVersion, focusRequestState.value) {
            val currentFocusRequestState = focusRequestState.value
            // AGENT-PLATFORM: the focused timeline takes over with rows of its own, a moment after it was made. The live one may have loaded the
            // event meanwhile, at a place that is another row's there, or past its end: the chat then opened at its very top
            val areFocusedItemsHere = areItemsDetached == (timelineController.detachedTimelineMode() != null)
            if (areFocusedItemsHere && currentFocusRequestState is FocusRequestState.Success && !currentFocusRequestState.rendered) {
                val eventId = currentFocusRequestState.eventId
                if (timelineItemIndexer.isKnown(eventId)) {
                    val index = timelineItemIndexer.indexOf(eventId)
                    focusRequestState.value = FocusRequestState.Success(eventId = eventId, index = index)
                } else {
                    Timber.w("Unknown timeline item for focused item, can't render focus")
                }
            }
        }

        val typingNotificationState = typingNotificationPresenter.present()
        val roomCallState = roomCallStatePresenter.present()
        val userEventPermissions by room.userEventPermissionsAsState()
        val renderReadReceipts by sessionPreferencesStore.isRenderReadReceiptsEnabled().collectAsState(initial = true)
        // AGENT-PLATFORM: the room's live timeline draws its ticks and Seen by from the read progress (W3 § 4)
        val readProgressState by timelineItemsFactory.readProgress.collectAsState()
        val readProgress = remember(readProgressState, renderReadReceipts) {
            SpiralReadProgress(readProgressState, isShown = renderReadReceipts, seenBy = timelineItemsFactory::seenBy).takeIf { seen.isTracking }
        }
        // AGENT-PLATFORM: typing is TimelineState's, so a typing change doesn't remake the room info every row takes (A15 § 10.2)
        val timelineRoomInfo by remember(roomCallState, roomInfo, renderReadReceipts) {
            derivedStateOf {
                TimelineRoomInfo(
                    currentUserId = room.sessionId,
                    name = roomInfo.name,
                    isDm = roomInfo.isDm,
                    renderReadReceipts = renderReadReceipts,
                    userHasPermissionToSendMessage = userEventPermissions.canSendMessage,
                    userHasPermissionToSendReaction = userEventPermissions.canSendReaction,
                    roomCallState = roomCallState,
                    pinnedEventIds = roomInfo.pinnedEventIds,
                    predecessorRoom = room.predecessorRoom(),
                )
            }
        }

        LaunchedEffect(focusRequestState.value) {
            Timber.tag(tag).d("Timeline: $timelineMode | focus state: ${focusRequestState.value}")
        }

        val shownTimelineItems = spiralPollSends.shownIn(timelineItems) // AGENT-PLATFORM (1.0.5): votes not counted yet
        return TimelineState(
            timelineItems = shownTimelineItems,
            timelineMode = timelineMode,
            timelineRoomInfo = timelineRoomInfo,
            newEventState = newEventState.value,
            isLive = isLive,
            focusRequestState = focusRequestState.value,
            messageShieldDialogData = messageShieldDialogData.value,
            resolveVerifiedUserSendFailureState = resolveVerifiedUserSendFailureState,
            sendFailureDialogState = sendFailureDialogState,
            displayThreadSummaries = displayThreadSummaries,
            displayJumpToUnread = displayJumpToUnread,
            jumpToUnread = jumpToUnread.value,
            selectionState = selectionState.value,
            useNewTimelineEventRenderer = useNewTimelineEventRenderer,
            seen = seenState, // AGENT-PLATFORM
            readProgress = readProgress, // AGENT-PLATFORM
            typingNotificationState = typingNotificationState, // AGENT-PLATFORM
            timelineFontScale = timelineFontScale,
            areTimelineAnimationsEnabled = areTimelineAnimationsEnabled,
            eventSink = ::handleEvent,
        )
    }

    private suspend fun focusOnEvent(
        eventId: EventId,
        focusRequestState: MutableState<FocusRequestState>,
    ) {
        if (timelineItemIndexer.isKnown(eventId)) {
            val index = timelineItemIndexer.indexOf(eventId)
            focusRequestState.value = FocusRequestState.Success(eventId = eventId, index = index)
            seen.onFocusFound() // AGENT-PLATFORM: a drag may cancel the scroll to it, and its render with it
            return
        }

        Timber.tag(tag).d("Event $eventId not found in the loaded timeline, loading a focused timeline")
        focusRequestState.value = FocusRequestState.Loading(eventId = eventId)

        val threadId = room.threadRootIdForEvent(eventId).getOrElse {
            focusRequestState.value = FocusRequestState.Failure(it)
            seen.onFocusCleared() // AGENT-PLATFORM: it will never appear
            return
        }

        if (timelineController.mainTimelineMode() is Timeline.Mode.Thread && threadId == null) {
            // We are in a thread timeline, and the event isn't part of a thread, we need to navigate back to the room
            focusRequestState.value = FocusRequestState.None
            seen.onFocusCleared() // AGENT-PLATFORM
            navigator.navigateToRoom(room.roomId, eventId, calculateServerNamesForRoom(room))
        } else {
            Timber.tag(tag).d("Focusing on event $eventId - thread $threadId")
            timelineController.focusOnEvent(eventId, threadId)
                .onSuccess { result ->
                    when (result) {
                        is EventFocusResult.FocusedOnLive -> {
                            focusRequestState.value = FocusRequestState.Success(eventId = eventId)
                            seen.onFocusFound() // AGENT-PLATFORM
                        }
                        is EventFocusResult.IsInThread -> {
                            val currentThreadId = (timelineController.mainTimelineMode() as? Timeline.Mode.Thread)?.threadRootId
                            if (currentThreadId == result.threadId) {
                                // It's the same thread, we just focus on the event
                                focusRequestState.value = FocusRequestState.Success(eventId = eventId)
                                seen.onFocusFound() // AGENT-PLATFORM
                            } else {
                                focusRequestState.value = FocusRequestState.Success(eventId = result.threadId.asEventId())
                                seen.onFocusCleared() // AGENT-PLATFORM: the event is shown in its thread, not here
                                // It's part of a thread we're not in, let's open it in another timeline
                                navigator.navigateToThread(result.threadId, eventId)
                            }
                        }
                    }
                }
                .onFailure {
                    focusRequestState.value = FocusRequestState.Failure(it)
                    seen.onFocusCleared() // AGENT-PLATFORM: it will never appear
                }
        }
    }

    /**
     * This method compute the hasNewItem state passed as a [MutableState] each time the timeline items size changes.
     * Basically, if we got new timeline event from sync or local, either from us or another user, we update the state so we tell we have new items.
     * The state never goes back to None from this method, but need to be reset from somewhere else.
     */
    private suspend fun computeNewItemState(
        timelineItems: ImmutableList<TimelineItem>,
        prevMostRecentItemId: MutableState<UniqueId?>,
        newEventState: MutableState<NewEventState>,
    ) = withContext(dispatchers.computation) {
        // FromMe is prioritized over FromOther, so skip if we already have a FromMe
        if (newEventState.value == NewEventState.FromMe) {
            return@withContext
        }
        val newMostRecentItem = timelineItems.firstOrNull {
            // Ignore typing item
            (it as? TimelineItem.Virtual)?.model !is TimelineItemTypingNotificationModel
        }
        val prevMostRecentItemIdValue = prevMostRecentItemId.value
        val newMostRecentItemId = newMostRecentItem?.identifier()
        val hasNewEvent = prevMostRecentItemIdValue != null &&
            newMostRecentItem is TimelineItem.Event &&
            newMostRecentItem.origin != TimelineItemEventOrigin.PAGINATION &&
            newMostRecentItemId != prevMostRecentItemIdValue

        if (hasNewEvent) {
            // AGENT-PLATFORM: to the end only for what this device sends; another device's is followed only at the end (W3 § 3.8)
            val isSentHere = newMostRecentItem.isMine && newMostRecentItem.origin == TimelineItemEventOrigin.LOCAL
            newEventState.value = if (isSentHere) NewEventState.FromMe else NewEventState.FromOther
        }
        prevMostRecentItemId.value = newMostRecentItemId
    }

    // AGENT-PLATFORM (1.0.5): an edit, removal or reaction pending on the item, sent again or dropped through the timeline that shows it
    private fun TimelineItem.Event.pendingSendOnThisTimeline() = spiralPendingSend(timelineController::retrySend, timelineController::abortSend)

    private fun CoroutineScope.sendReadReceiptIfNeeded(
        firstVisibleIndex: Int,
        timelineItems: ImmutableList<TimelineItem>,
        lastReadReceiptId: MutableState<EventId?>,
        readReceiptType: ReceiptType,
    ) = launch(dispatchers.computation) {
        // If we are at the bottom of timeline, we mark the room as read.
        if (firstVisibleIndex == 0) {
            timelineController.invokeOnCurrentTimeline {
                markAsRead(receiptType = readReceiptType)
            }
        } else {
            // Get last valid EventId seen by the user, as the first index might refer to a Virtual item
            val eventId = getLastEventIdBeforeOrAt(firstVisibleIndex, timelineItems)
            if (eventId != null && eventId != lastReadReceiptId.value) {
                lastReadReceiptId.value = eventId
                timelineController.invokeOnCurrentTimeline {
                    sendReadReceipt(eventId = eventId, receiptType = readReceiptType)
                }
            }
        }
    }

    private fun getLastEventIdBeforeOrAt(index: Int, items: ImmutableList<TimelineItem>): EventId? {
        for (i in index until items.count()) {
            val item = items[i]
            if (item is TimelineItem.Event) {
                return item.eventId
            }
        }
        return null
    }
}

private fun FocusRequestState.onFocusEventRender(): FocusRequestState {
    return when (this) {
        is FocusRequestState.Success -> copy(rendered = true)
        FocusRequestState.None,
        is FocusRequestState.Requested,
        is FocusRequestState.Loading,
        is FocusRequestState.Failure -> this
    }
}

private fun FocusRequestState.isPending(): Boolean {
    return when (this) {
        is FocusRequestState.Requested,
        is FocusRequestState.Loading -> true
        is FocusRequestState.Success -> !rendered
        FocusRequestState.None,
        is FocusRequestState.Failure -> false
    }
}

// Workaround for not having the server names available, get possible server names from the user ids of the room members
private fun calculateServerNamesForRoom(room: JoinedRoom): List<String> {
    // If we have no room members, return right ahead
    val serverNames = room.membersStateFlow.value.roomMembers() ?: return emptyList()

    // Otherwise get the three most common server names from the user ids of the room members
    return serverNames
        .mapNotNull { it.userId.domainName }
        .groupingBy { it }
        .eachCount()
        .let { map ->
            map.keys.sortedByDescending { map[it] }
        }
        .take(3)
}

// AGENT-PLATFORM: at most one rebuild of the rows per window, the newest state (W3 § 2.2)
private val REBUILD_WINDOW = 50.milliseconds
