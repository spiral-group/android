/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.preferences.impl.notifications

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.preferences.api.NotificationSettingsSection // AGENT-PLATFORM
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.di.SessionScope

@ContributesNode(SessionScope::class)
@AssistedInject
class NotificationSettingsNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val presenter: NotificationSettingsPresenter,
    private val sections: Set<NotificationSettingsSection>, // AGENT-PLATFORM: the feed's part (W10 § 8.4)
) : Node(buildContext, plugins = plugins) {
    interface Callback : Plugin {
        fun navigateToEditDefaultNotificationSetting(isOneToOne: Boolean)
        fun navigateToTroubleshootNotifications()
    }

    private val callback: Callback = callback()

    // AGENT-PLATFORM: the sections of [place], in the set's order
    @Composable
    private fun Sections(place: NotificationSettingsSection.Place) {
        sections.filter { it.place == place }.forEach { it.Content() }
    }

    @Composable
    override fun View(modifier: Modifier) {
        val state = presenter.present()
        NotificationSettingsView(
            state = state,
            onOpenEditDefault = callback::navigateToEditDefaultNotificationSetting,
            onBackClick = ::navigateUp,
            onTroubleshootNotificationsClick = callback::navigateToTroubleshootNotifications,
            modifier = modifier,
            feedSection = { Sections(NotificationSettingsSection.Place.AfterMessages) }, // AGENT-PLATFORM
        )
    }
}
