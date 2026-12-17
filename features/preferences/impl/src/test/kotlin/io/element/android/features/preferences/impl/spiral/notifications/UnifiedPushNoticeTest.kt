/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.preferences.impl.spiral.notifications

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.preferences.impl.notifications.NotificationSettingsState
import io.element.android.features.preferences.impl.notifications.NotificationSettingsView
import io.element.android.features.preferences.impl.notifications.aDistributor
import io.element.android.features.preferences.impl.notifications.aNotificationSettingsState
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.pushproviders.api.Distributor
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentSetOf
import org.junit.Test
import org.robolectric.annotation.Config

/** A13 § 10: what UnifiedPush doesn't bring, said under the provider row and once in the choice dialog, and nowhere else. */
@Config(qualifiers = "h3000dp")
class UnifiedPushNoticeTest : RobolectricTest() {
    private val firebase = aDistributor("Firebase")
    private val ntfy = aDistributor("ntfy", "app.id1")

    private fun noticeCount(state: NotificationSettingsState): Int {
        var count = 0
        runAndroidComposeUiTest<ComponentActivity> {
            setContent {
                NotificationSettingsView(state = state, onOpenEditDefault = {}, onTroubleshootNotificationsClick = {}, onBackClick = {})
            }
            val notice = activity!!.getString(SpiralStrings.screen_notification_settings_unified_push_notice)
            count = onAllNodesWithText(notice).fetchSemanticsNodes().size
        }
        return count
    }

    private fun unifiedPush(current: AsyncData<Distributor>) = aNotificationSettingsState(
        availablePushDistributors = listOf(firebase, ntfy),
        currentPushDistributor = current,
        isUnifiedPush = true,
        unifiedPushDistributors = setOf(ntfy),
    )

    @Test
    fun `the notice is under the row once UnifiedPush is known, and stays while it switches distributors`() {
        assertWithMessage("success").that(noticeCount(unifiedPush(AsyncData.Success(ntfy)))).isEqualTo(1)
        assertWithMessage("switching").that(noticeCount(unifiedPush(AsyncData.Loading(ntfy)))).isEqualTo(1)
        assertWithMessage("first load").that(noticeCount(unifiedPush(AsyncData.Loading()))).isEqualTo(0)
        assertWithMessage("failure").that(noticeCount(unifiedPush(AsyncData.Failure(Exception("x"))))).isEqualTo(0)
    }

    @Test
    fun `the choice dialog says it once above the choices however many are UnifiedPush, and not without one`() {
        val ntfy2 = aDistributor("ntfy", "app.id2")
        val nextPush = aDistributor("NextPush", "app.id3")
        val onFirebase = aNotificationSettingsState(
            availablePushDistributors = listOf(firebase, ntfy, ntfy2, nextPush),
            currentPushDistributor = AsyncData.Success(firebase),
            unifiedPushDistributors = setOf(ntfy, ntfy2, nextPush),
            showChangePushProviderDialog = true,
        )
        // Firebase is the provider: no row notice, one dialog subtitle for three UnifiedPush options
        assertWithMessage("three UnifiedPush choices").that(noticeCount(onFirebase)).isEqualTo(1)
        // UnifiedPush is the provider: the row's notice and the dialog's one
        val onNtfy = onFirebase.copy(currentPushDistributor = AsyncData.Success(ntfy), isUnifiedPush = true)
        assertWithMessage("row and dialog").that(noticeCount(onNtfy)).isEqualTo(2)
        val noUnifiedPush = onFirebase.copy(unifiedPushDistributors = persistentSetOf())
        assertWithMessage("no UnifiedPush choice").that(noticeCount(noUnifiedPush)).isEqualTo(0)
    }

    @Test
    fun `a phone with Firebase alone shows no advanced settings`() {
        val firebaseOnly = aNotificationSettingsState(availablePushDistributors = listOf(firebase), currentPushDistributor = AsyncData.Success(firebase))
        assertThat(firebaseOnly.showAdvancedSettings).isFalse()
        assertThat(noticeCount(firebaseOnly)).isEqualTo(0)
    }
}
