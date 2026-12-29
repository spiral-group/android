/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl

import android.app.Activity
import android.content.Context
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column // AGENT-PLATFORM
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState // AGENT-PLATFORM
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import com.bumble.appyx.core.lifecycle.subscribe
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.knockrequests.api.banner.KnockRequestsBannerRenderer
import io.element.android.features.messages.impl.actionlist.ActionListPresenter
import io.element.android.features.messages.impl.actionlist.model.TimelineItemActionPostProcessor
import io.element.android.features.messages.impl.attachments.Attachment
import io.element.android.features.messages.impl.messagecomposer.MessageComposerEvent
import io.element.android.features.messages.impl.messagecomposer.MessageComposerPresenter
import io.element.android.features.messages.impl.messagecomposer.composerEmojiPickerContent
import io.element.android.features.messages.impl.spiral.drafts.SpiralPostHosts // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.media.MediaReplyRequests // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.media.MediaReplyRequestsEffect // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.media.isForMainTimeline // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.posts.spiralPostTimeline // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.posts.underPostViewer // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.ui.SpiralAgentsAttachmentRow // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.ui.SpiralRoomToolsSlots // AGENT-PLATFORM
import io.element.android.features.messages.impl.timeline.TimelineController
import io.element.android.features.messages.impl.timeline.TimelineEvent
import io.element.android.features.messages.impl.timeline.TimelinePresenter
import io.element.android.features.messages.impl.timeline.TimelineSelectionOwner
import io.element.android.features.messages.impl.timeline.components.customreaction.CustomReactionBottomSheet
import io.element.android.features.messages.impl.timeline.di.LocalTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.TimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.roommembermoderation.api.ModerationAction
import io.element.android.features.roommembermoderation.api.RoomMemberModerationEvent
import io.element.android.features.roommembermoderation.api.RoomMemberModerationRenderer
import io.element.android.features.roomtools.api.RoomToolsBannerRenderer // AGENT-PLATFORM
import io.element.android.features.spiralpost.api.LocalSpiralPostTimeline // AGENT-PLATFORM
import io.element.android.features.spiralpost.api.SpiralPostTimeline // AGENT-PLATFORM
import io.element.android.libraries.androidutils.browser.openUrlInChromeCustomTab
import io.element.android.libraries.androidutils.system.openUrlInExternalApp
import io.element.android.libraries.androidutils.system.toast
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.designsystem.utils.OnLifecycleEvent
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.emoji.api.picker.EmojiPickerRenderer
import io.element.android.libraries.matrix.api.analytics.toAnalyticsViewRoom
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.api.permalink.PermalinkParser
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.alias.matches
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.TimelineItemDebugInfo
import io.element.android.libraries.matrix.ui.media.contentvalidation.EventContentValidationCache
import io.element.android.libraries.matrix.ui.media.contentvalidation.LocalEventContentValidationState
import io.element.android.libraries.matrix.ui.model.getBestName
import io.element.android.libraries.mediaplayer.api.MediaPlayer
import io.element.android.libraries.ui.utils.a11y.hasExternalKeyboard
import io.element.android.libraries.ui.utils.a11y.isTalkbackActive
import io.element.android.services.analytics.api.AnalyticsLongRunningTransaction.LoadMessagesUi
import io.element.android.services.analytics.api.AnalyticsService
import io.element.android.services.analytics.api.finishLongRunningTransaction
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@ContributesNode(RoomScope::class)
@AssistedInject
class MessagesNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    @ApplicationContext private val context: Context,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
    private val room: JoinedRoom,
    private val analyticsService: AnalyticsService,
    messageComposerPresenterFactory: MessageComposerPresenter.Factory,
    timelinePresenterFactory: TimelinePresenter.Factory,
    presenterFactory: MessagesPresenter.Factory,
    actionListPresenterFactory: ActionListPresenter.Factory,
    private val timelineItemPresenterFactories: TimelineItemPresenterFactories,
    spiralPostTimelineFactory: SpiralPostTimeline.Factory, // AGENT-PLATFORM: the timeline's live posts (W9 § 4.1)
    private val mediaPlayer: MediaPlayer,
    private val permalinkParser: PermalinkParser,
    private val knockRequestsBannerRenderer: KnockRequestsBannerRenderer,
    private val roomToolsBannerRenderer: RoomToolsBannerRenderer, // AGENT-PLATFORM: the room's tools (W6 § 6)
    private val spiralPostHosts: SpiralPostHosts, // AGENT-PLATFORM: interactive posts' generation (I6)
    private val roomMemberModerationRenderer: RoomMemberModerationRenderer,
    private val eventContentValidationCache: EventContentValidationCache,
    private val emojiPickerRenderer: EmojiPickerRenderer,
    private val timelineController: TimelineController,
    private val mediaReplyRequests: MediaReplyRequests, // AGENT-PLATFORM: Reply from the media viewer (W10 § 6.1)
) : Node(buildContext, plugins = plugins), MessagesNavigator, TimelineSelectionOwner {
    private val spiralPosts = spiralPostTimeline(spiralPostTimelineFactory) // AGENT-PLATFORM

    data class Inputs(
        val focusedEventId: EventId?,
    ) : NodeInputs

    private val inputs = inputs<Inputs>()
    private val callback: Callback = callback()

    private val timelinePresenter = timelinePresenterFactory.create(timelineController = timelineController, this)
    private val presenter = presenterFactory.create(
        navigator = this,
        composerPresenter = messageComposerPresenterFactory.create(timelineController, this, threadRoot = null),
        timelinePresenter = timelinePresenter,
        actionListPresenter = actionListPresenterFactory.create(
            postProcessor = TimelineItemActionPostProcessor.Default,
            timelineMode = timelineController.mainTimelineMode(),
        ),
        timelineController = timelineController,
    )

    interface Callback : Plugin {
        fun handleEventClick(timelineMode: Timeline.Mode, event: TimelineItem.Event, canUseOverlay: Boolean): Boolean
        fun handleGalleryItemClick(event: TimelineItem.Event, galleryItemIndex: Int, canUseOverlay: Boolean): Boolean
        fun navigateToPreviewAttachments(attachments: ImmutableList<Attachment>, inReplyToEventId: EventId?)
        fun navigateToRoomMemberDetails(userId: UserId)
        fun handlePermalinkClick(data: PermalinkData)
        fun navigateToEventDebugInfo(eventId: EventId?, debugInfo: TimelineItemDebugInfo)
        fun forwardEvents(eventIds: List<EventId>)
        fun navigateToReportMessage(eventId: EventId, senderId: UserId)
        fun navigateToSendLocation()
        fun navigateToCreatePoll()
        fun navigateToEditPoll(eventId: EventId)
        fun navigateToCurrentLiveLocation()
        fun navigateToRoomCall(roomId: RoomId, isAudioCall: Boolean)
        fun navigateToThread(threadRootId: ThreadId, focusedEventId: EventId?)
        fun navigateToRoomDetails()
        fun navigateToPinnedMessagesList()
        fun navigateToKnockRequestsList()
        fun navigateToRoomTools() = Unit // AGENT-PLATFORM: the chat's tools (W6 § 3)
        fun navigateToDeveloperSettings() // AGENT-PLATFORM: no threads button (decision 344)

        fun navigateToAvatarPreview(username: String, avatarUrl: String)
    }

    override fun onBuilt() {
        super.onBuilt()
        lifecycle.subscribe(
            onCreate = {
                sessionCoroutineScope.launch { analyticsService.capture(room.toAnalyticsViewRoom()) }
            },
            onResume = {
                analyticsService.finishLongRunningTransaction(LoadMessagesUi)
                timelinePresenter.seen.onNodeResumed() // AGENT-PLATFORM: the chat is in front (W3 § 3.3)
            },
            onPause = { timelinePresenter.seen.onNodePaused() }, // AGENT-PLATFORM
            onDestroy = {
                mediaPlayer.close()
                timelinePresenter.seen.stop() // AGENT-PLATFORM: every way of leaving sends what was seen (W3 § 3.3)
            }
        )
    }

    private fun onLinkClick(
        activity: Activity,
        darkTheme: Boolean,
        url: String,
        eventSink: (TimelineEvent) -> Unit,
        customTab: Boolean
    ) {
        when (val permalink = permalinkParser.parse(url)) {
            is PermalinkData.UserLink -> {
                // Open the room member profile, it will fallback to
                // the user profile if the user is not in the room
                callback.navigateToRoomMemberDetails(permalink.userId)
            }
            is PermalinkData.RoomLink -> {
                handleRoomLinkClick(permalink, eventSink)
            }
            is PermalinkData.FallbackLink -> {
                if (customTab) {
                    activity.openUrlInChromeCustomTab(null, darkTheme, url)
                } else {
                    activity.openUrlInExternalApp(url)
                }
            }
            is PermalinkData.RoomEmailInviteLink -> {
                activity.openUrlInChromeCustomTab(null, darkTheme, url)
            }
        }
    }

    private fun handleRoomLinkClick(
        roomLink: PermalinkData.RoomLink,
        eventSink: (TimelineEvent) -> Unit,
    ) {
        if (room.matches(roomLink.roomIdOrAlias)) {
            val eventId = roomLink.eventId
            if (eventId != null) {
                eventSink(TimelineEvent.FocusOnEvent(eventId))
            } else {
                // Click on the same room, ignore
                displaySameRoomToast()
            }
        } else {
            callback.handlePermalinkClick(roomLink)
        }
    }

    override fun navigateToEventDebugInfo(eventId: EventId?, debugInfo: TimelineItemDebugInfo) {
        callback.navigateToEventDebugInfo(eventId, debugInfo)
    }

    override fun forwardEvents(eventIds: List<EventId>) {
        callback.forwardEvents(eventIds)
    }

    override fun exitTimelineSelection() {
        timelinePresenter.exitSelectionMode()
    }

    override fun navigateToReportMessage(eventId: EventId, senderId: UserId) {
        callback.navigateToReportMessage(eventId, senderId)
    }

    override fun navigateToEditPoll(eventId: EventId) {
        callback.navigateToEditPoll(eventId)
    }

    override fun navigateToPreviewAttachments(attachments: ImmutableList<Attachment>, inReplyToEventId: EventId?) {
        callback.navigateToPreviewAttachments(attachments, inReplyToEventId)
    }

    override fun navigateToRoom(roomId: RoomId, eventId: EventId?, serverNames: List<String>) {
        if (roomId == room.roomId) {
            displaySameRoomToast()
        } else {
            val permalinkData = PermalinkData.RoomLink(roomId.toRoomIdOrAlias(), eventId, viaParameters = serverNames.toImmutableList())
            callback.handlePermalinkClick(permalinkData)
        }
    }

    override fun navigateToMember(userId: UserId) {
        callback.navigateToRoomMemberDetails(userId)
    }

    override fun navigateToThread(threadRootId: ThreadId, focusedEventId: EventId?) {
        callback.navigateToThread(threadRootId, focusedEventId)
    }

    override fun navigateToDeveloperSettings() {
        callback.navigateToDeveloperSettings()
    }

    override fun navigateToCurrentLiveLocation() {
        callback.navigateToCurrentLiveLocation()
    }

    private fun displaySameRoomToast() {
        context.toast(R.string.screen_room_permalink_same_room_android)
    }

    override fun close() = navigateUp()

    @Composable
    override fun View(modifier: Modifier) {
        val activity = requireNotNull(LocalActivity.current)
        val isDark = ElementTheme.isLightTheme.not()
        val canUseOverlay = !isTalkbackActive() && !hasExternalKeyboard()
        CompositionLocalProvider(
            LocalTimelineItemPresenterFactories provides timelineItemPresenterFactories,
            LocalSpiralPostTimeline provides spiralPosts, // AGENT-PLATFORM
            LocalEventContentValidationState provides eventContentValidationCache,
        ) {
            val state = presenter.present()
            val toolsBanner = roomToolsBannerRenderer.present() // AGENT-PLATFORM

            OnLifecycleEvent { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> state.composerState.eventSink(MessageComposerEvent.SaveDraft)
                    Lifecycle.Event.ON_CREATE,
                    Lifecycle.Event.ON_START,
                    Lifecycle.Event.ON_RESUME,
                    Lifecycle.Event.ON_STOP,
                    Lifecycle.Event.ON_DESTROY,
                    Lifecycle.Event.ON_ANY -> Unit
                }
            }
            MessagesView(
                state = state,
                onBackClick = { navigateUp() }, // AGENT-PLATFORM: back pops at once; the receipts go with the node (W3 § 3.3)
                onRoomDetailsClick = callback::navigateToRoomDetails,
                onEventContentClick = { isLive, event ->
                    if (isLive) {
                        callback.handleEventClick(timelineController.mainTimelineMode(), event, canUseOverlay)
                    } else {
                        val detachedTimelineMode = timelineController.detachedTimelineMode()
                        if (detachedTimelineMode != null) {
                            callback.handleEventClick(detachedTimelineMode, event, canUseOverlay)
                        } else {
                            false
                        }
                    }
                },
                onGalleryEventItemClick = { isLive, event, index ->
                    if (isLive || timelineController.detachedTimelineMode() != null) {
                        callback.handleGalleryItemClick(event, index, canUseOverlay)
                    } else {
                        false
                    }
                },
                onUserDataClick = callback::navigateToRoomMemberDetails,
                onLinkClick = { url, customTab ->
                    onLinkClick(
                        activity = activity,
                        darkTheme = isDark,
                        url = url,
                        eventSink = state.timelineState.eventSink,
                        customTab = customTab,
                    )
                },
                onSendLocationClick = callback::navigateToSendLocation,
                onCreatePollClick = callback::navigateToCreatePoll,
                onJoinCallClick = { isAudioCall ->
                    callback.navigateToRoomCall(room.roomId, isAudioCall)
                },
                onViewAllPinnedMessagesClick = callback::navigateToPinnedMessagesList,
                modifier = modifier.underPostViewer(spiralPosts.isViewerOpen.collectAsState().value), // AGENT-PLATFORM
                knockRequestsBannerView = {
                    knockRequestsBannerRenderer.View(
                        modifier = Modifier,
                        onViewRequestsClick = callback::navigateToKnockRequestsList,
                    )
                },
                // AGENT-PLATFORM: the tools' banner, its chip beside a pinned message, and «Agents» in the composer's «+» (W6 §§ 3, 6)
                spiralRoomTools = SpiralRoomToolsSlots(
                    isBannerVisible = toolsBanner.isVisible,
                    banner = { roomToolsBannerRenderer.Banner(toolsBanner, callback::navigateToRoomTools, Modifier) },
                    chip = { roomToolsBannerRenderer.Chip(toolsBanner, callback::navigateToRoomTools, Modifier) },
                    attachmentRow = { dismiss ->
                        Column {
                            spiralPostHosts.AttachmentRow(dismiss)
                            SpiralAgentsAttachmentRow(onClick = {
                                dismiss()
                                callback.navigateToRoomTools()
                            })
                        }
                    },
                ),
                customReactionBottomSheet = {
                    CustomReactionBottomSheet(
                        state = state.customReactionState,
                        onSelectEmoji = { uniqueId, emoji ->
                            state.eventSink(MessagesEvent.ToggleReaction(emoji.unicode, uniqueId))
                        },
                        emojiPickerRenderer = emojiPickerRenderer,
                    )
                },
                composerEmojiPicker = composerEmojiPickerContent(state.composerState, emojiPickerRenderer), // AGENT-PLATFORM: no threads button (decision 344)
            )
            roomMemberModerationRenderer.Render(
                state = state.roomMemberModerationState,
                onSelectAction = { action, target ->
                    when (action) {
                        is ModerationAction.DisplayProfile -> callback.navigateToRoomMemberDetails(target.userId)
                        ModerationAction.KickUser,
                        ModerationAction.BanUser,
                        ModerationAction.UnbanUser -> state.roomMemberModerationState.eventSink(RoomMemberModerationEvent.ProcessAction(action, target))
                    }
                },
                onAvatarClick = { user ->
                    user.avatarUrl?.let { url ->
                        callback.navigateToAvatarPreview(user.getBestName(), url)
                    }
                },
                modifier = Modifier,
            )

            // AGENT-PLATFORM: Reply asked for in the media viewer over this chat (W10 § 6.1)
            MediaReplyRequestsEffect(mediaReplyRequests, accepts = { it.isForMainTimeline() }) { eventId ->
                state.eventSink(MessagesEvent.ReplyTo(eventId))
            }
            // AGENT-PLATFORM: a post open full screen, over the whole room (W9 § 4.8); over it, within its keyboard focus, interactive posts'
            // generation and the line about refused moves; a post published from a thread over this room is gone to as a link is (I6)
            spiralPosts.Viewer(over = { spiralPostHosts.Overlays(onShowPost = { state.timelineState.eventSink(TimelineEvent.FocusOnEvent(it)) }) })
            var focusedEventId by rememberSaveable {
                mutableStateOf(inputs.focusedEventId)
            }
            LaunchedEffect(focusedEventId) {
                val eventId = focusedEventId
                if (eventId != null) {
                    state.timelineState.eventSink(TimelineEvent.FocusOnEvent(eventId))
                    focusedEventId = null
                }
            }
        }
    }
}
