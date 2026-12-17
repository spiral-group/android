/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import dev.zacsweers.metro.ContributesIntoSet
import io.element.android.features.preferences.api.NotificationSettingsSection
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.feed.api.FeedAnswerStore
import io.element.android.libraries.feed.api.FeedService

/** The feed's section of the notification settings (W12 § 6.11, W10 § 8.4), after Element's message sections. */
@ContributesIntoSet(SessionScope::class)
class FeedNotificationSettingsSection(
    private val service: FeedService,
    private val answers: FeedAnswerStore,
) : NotificationSettingsSection {
    override val place = NotificationSettingsSection.Place.AfterMessages

    @Composable
    override fun Content() {
        // Read while the settings show; a change on its way ends with the screen
        val scope = rememberCoroutineScope()
        val presenter = remember(scope) { FeedNotificationSettingsPresenter(service, answers, scope) }
        FeedNotificationSettingsView(state = presenter.present())
    }
}
