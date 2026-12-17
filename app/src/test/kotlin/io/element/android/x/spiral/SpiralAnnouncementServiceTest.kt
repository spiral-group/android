/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.features.announcement.api.Announcement
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralAnnouncementServiceTest {
    @Test
    fun `nothing is announced`() = runTest {
        val service = SpiralAnnouncementService()
        service.showAnnouncement(Announcement.NewNotificationSound)
        service.showAnnouncement(Announcement.MultiAccount)
        assertThat(service.announcementsToShowFlow().first()).isEmpty()
    }
}
