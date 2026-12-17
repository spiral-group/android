/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.notifications.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.appconfig.NotificationConfig
import org.junit.Test

class InviteNotificationActionsTest {
    /** Reject declines with no question, and the person's own assistant's chat is created once (W5 § 12.1); iOS shows none either. */
    @Test
    fun `an invite's notification has no Accept and no Reject`() {
        assertThat(NotificationConfig.SHOW_ACCEPT_AND_DECLINE_INVITE_ACTIONS).isFalse()
    }
}
