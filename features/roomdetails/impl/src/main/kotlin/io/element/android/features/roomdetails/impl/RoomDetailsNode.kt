/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.roomdetails.impl

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.bumble.appyx.core.lifecycle.subscribe
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import im.vector.app.features.analytics.plan.MobileScreen
import io.element.android.annotations.ContributesNode
import io.element.android.features.hometabs.api.HomeRoutes // AGENT-PLATFORM
import io.element.android.features.leaveroom.api.LeaveRoomRenderer
import io.element.android.features.roomdetails.impl.spiral.OwnAgentPage // AGENT-PLATFORM
import io.element.android.features.roomdetails.impl.spiral.SpiralRoomDetailsPresenter // AGENT-PLATFORM
import io.element.android.features.roomdetails.impl.spiral.SpiralRoomDetailsView // AGENT-PLATFORM
import io.element.android.features.roomdetails.impl.spiral.ownAgentRoute // AGENT-PLATFORM
import io.element.android.features.roomdetails.impl.spiral.roomShareLink // AGENT-PLATFORM
import io.element.android.libraries.agents.api.model.AgentId // AGENT-PLATFORM
import io.element.android.libraries.androidutils.system.startSharePlainTextIntent
import io.element.android.libraries.architecture.appyx.launchMolecule
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.spirallinks.SpiralLinks // AGENT-PLATFORM
import io.element.android.services.analytics.api.AnalyticsService
import io.element.android.libraries.androidutils.R as AndroidUtilsR

@ContributesNode(RoomScope::class)
@AssistedInject
class RoomDetailsNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: SpiralRoomDetailsPresenter.Factory, // AGENT-PLATFORM: Element's presenter with Spiral's part (A16-2)
    // AGENT-PLATFORM: no room: Share reads its link from the state
    private val analyticsService: AnalyticsService,
    private val leaveRoomRenderer: LeaveRoomRenderer,
    private val spiralLinks: SpiralLinks, // AGENT-PLATFORM
    private val homeRoutes: HomeRoutes, // AGENT-PLATFORM: an own agent's pages are the Agents tab's
) : Node(buildContext, plugins = plugins), RoomDetailsNavigator {
    interface Callback : Plugin {
        fun navigateBack()
        fun navigateToRoomMemberList()
        fun navigateToInviteMembers()
        fun navigateToRoomDetailsEdit()
        fun navigateToRoomNotificationSettings()
        fun navigateToAvatarPreview(name: String, url: String)
        fun navigateToPollHistory()
        fun navigateToMediaGallery()
        fun navigateToAdminSettings()
        fun navigateToPinnedMessagesList()
        fun navigateToKnockRequestsList()
        fun navigateToSecurityAndPrivacy()
        fun navigateToRoomMemberDetails(userId: UserId)
        fun navigateToRoomCall(callIntent: CallIntent)
        fun navigateToReportRoom()
        fun navigateToSelectNewOwnersWhenLeaving()
        fun navigateToRoomTools() // AGENT-PLATFORM: the Agents row (A20)
        fun navigateToThreadsList() // AGENT-PLATFORM: the Threads row (decision 344)
    }

    private val presenter = presenterFactory.create(this)
    private val callback: Callback = callback()

    init {
        lifecycle.subscribe(
            onResume = {
                analyticsService.screen(MobileScreen(screenName = MobileScreen.ScreenName.RoomDetails))
            }
        )
    }

    // AGENT-PLATFORM: the link is roomShareLink's, which knows the one-to-one chat; none, no Share (W2, § 8)
    private fun onShareRoom(context: Context, link: String) {
        context.startSharePlainTextIntent(
            activityResultLauncher = null,
            chooserTitle = context.getString(R.string.screen_room_details_share_room_title),
            text = link,
            noActivityFoundMessage = context.getString(AndroidUtilsR.string.error_no_compatible_app_found)
        )
    }

    private val stateFlow = launchMolecule { presenter.present() }

    fun onNewOwnersSelected() {
        stateFlow.value.details.eventSink(RoomDetailsEvent.LeaveRoom(needsConfirmation = false)) // AGENT-PLATFORM
    }

    @Composable
    override fun View(modifier: Modifier) {
        val context = LocalContext.current
        val state by stateFlow.collectAsState()

        val shareLink = roomShareLink(state.details, spiralLinks) // AGENT-PLATFORM

        fun onActionClick(action: RoomDetailsAction) {
            when (action) {
                RoomDetailsAction.Edit -> {
                    callback.navigateToRoomDetailsEdit()
                }
                RoomDetailsAction.AddTopic -> {
                    callback.navigateToRoomDetailsEdit()
                }
            }
        }

        SpiralRoomDetailsView( // AGENT-PLATFORM: W10 § 7.2
            state = state,
            modifier = modifier,
            goBack = ::navigateUp,
            onActionClick = ::onActionClick,
            onShareRoom = shareLink?.let { link -> { onShareRoom(context, link) } }, // AGENT-PLATFORM
            openRoomMemberList = callback::navigateToRoomMemberList,
            openRoomNotificationSettings = callback::navigateToRoomNotificationSettings,
            invitePeople = callback::navigateToInviteMembers,
            openAvatarPreview = callback::navigateToAvatarPreview,
            openPollHistory = callback::navigateToPollHistory,
            openMediaGallery = callback::navigateToMediaGallery,
            openAdminSettings = callback::navigateToAdminSettings,
            onJoinCallClick = callback::navigateToRoomCall,
            onPinnedMessagesClick = callback::navigateToPinnedMessagesList,
            onThreadsClick = callback::navigateToThreadsList, // AGENT-PLATFORM
            onSecurityAndPrivacyClick = callback::navigateToSecurityAndPrivacy,
            onProfileClick = callback::navigateToRoomMemberDetails,
            onReportRoomClick = callback::navigateToReportRoom,
            onOwnAgentClick = ::openOwnAgent, // AGENT-PLATFORM
            onAgentsClick = callback::navigateToRoomTools, // AGENT-PLATFORM
            leaveRoomView = {
                leaveRoomRenderer.Render(
                    state = state.details.leaveRoomState, // AGENT-PLATFORM
                    onSelectNewOwners = { callback.navigateToSelectNewOwnersWhenLeaving() },
                    modifier = Modifier
                )
            }
        )
    }

    // AGENT-PLATFORM: over the chat, so that Back comes back here
    private fun openOwnAgent(agentId: AgentId, page: OwnAgentPage) {
        homeRoutes.open(ownAgentRoute(agentId, page))
    }

    override fun onDone() {
        callback.navigateBack()
    }
}
