/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.services.appnavstate.impl

import android.util.Log
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import timber.log.Timber

/** The sync for a notification event is held, not set: two of them overlap, and the first to end doesn't stop the other's. */
class DefaultAppForegroundStateServiceTest {
    private val service = DefaultAppForegroundStateService()

    @Test
    fun `the sync for notification events stays on until the last holder lets it go`() {
        // The dropped pushes' sync, then a push's opportunistic sync while it runs
        service.updateIsSyncingNotificationEvent(true)
        service.updateIsSyncingNotificationEvent(true)
        // The push's ends first
        service.updateIsSyncingNotificationEvent(false)
        assertThat(service.isSyncingNotificationEvent.value).isTrue()
        service.updateIsSyncingNotificationEvent(false)
        assertThat(service.isSyncingNotificationEvent.value).isFalse()
    }

    @Test
    fun `a release with nothing held holds nothing back, says so in the log, and the next hold syncs again`() {
        val warnings = mutableListOf<String>()
        val tree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                if (priority == Log.WARN) warnings += message
            }
        }
        Timber.plant(tree)
        try {
            service.updateIsSyncingNotificationEvent(false)
        } finally {
            Timber.uproot(tree)
        }
        assertThat(warnings).hasSize(1)
        assertThat(service.isSyncingNotificationEvent.value).isFalse()
        service.updateIsSyncingNotificationEvent(true)
        assertThat(service.isSyncingNotificationEvent.value).isTrue()
        service.updateIsSyncingNotificationEvent(false)
        assertThat(service.isSyncingNotificationEvent.value).isFalse()
    }
}
