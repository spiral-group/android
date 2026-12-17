/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.startchat.impl.root

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.lifecycle.subscribe
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.core.plugin.plugins
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import im.vector.app.features.analytics.plan.MobileScreen
import io.element.android.annotations.ContributesNode
import io.element.android.features.hometabs.api.HomeRoute // AGENT-PLATFORM
import io.element.android.features.hometabs.api.HomeRoutes // AGENT-PLATFORM
import io.element.android.features.hometabs.api.SettingsTarget // AGENT-PLATFORM
import io.element.android.features.startchat.impl.StartChatNavigator
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.services.analytics.api.AnalyticsService

@ContributesNode(SessionScope::class)
@AssistedInject
class StartChatNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val presenter: StartChatPresenter,
    private val analyticsService: AnalyticsService,
    private val homeRoutes: HomeRoutes, // AGENT-PLATFORM: Invite to Spiral, as from Settings (A16-6)
) : Node(buildContext, plugins = plugins) {
    private val navigator = plugins<StartChatNavigator>().first()

    init {
        lifecycle.subscribe(
            onResume = { analyticsService.screen(MobileScreen(screenName = MobileScreen.ScreenName.StartChat)) }
        )
    }

    @Composable
    override fun View(modifier: Modifier) {
        val state = presenter.present()
        StartChatView(
            state = state,
            modifier = modifier,
            showsInviteFriends = true, // AGENT-PLATFORM: as Invite to Spiral, its screen (A16-6)
            onCloseClick = this::navigateUp,
            onNewRoomClick = navigator::onCreateNewRoom,
            onOpenDM = {
                navigator.onRoomCreated(roomIdOrAlias = it.toRoomIdOrAlias(), serverNames = emptyList())
            },
            onJoinByAddressClick = navigator::onShowJoinRoomByAddress,
            onInviteFriendsClick = { homeRoutes.open(HomeRoute.Settings(SettingsTarget.InviteToSpiral)) }, // AGENT-PLATFORM
            onRoomDirectorySearchClick = navigator::onOpenRoomDirectory
        )
    }
}
