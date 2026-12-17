/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.announcement.api.Announcement
import io.element.android.features.announcement.api.AnnouncementService
import io.element.android.features.announcement.impl.DefaultAnnouncementService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Announces nothing: upstream's announcements are about Element's features.
 */
@ContributesBinding(AppScope::class, replaces = [DefaultAnnouncementService::class])
class SpiralAnnouncementService : AnnouncementService {
    override suspend fun showAnnouncement(announcement: Announcement) = Unit

    override suspend fun onAnnouncementDismissed(announcement: Announcement) = Unit

    override fun announcementsToShowFlow(): Flow<List<Announcement>> = flowOf(emptyList())

    @Composable
    override fun Render(modifier: Modifier) = Unit
}
