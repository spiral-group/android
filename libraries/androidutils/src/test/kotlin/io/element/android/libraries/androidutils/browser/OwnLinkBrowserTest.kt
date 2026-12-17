/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.androidutils.browser

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import androidx.browser.customtabs.CustomTabsService
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.androidutils.R
import io.element.android.libraries.androidutils.toast.FakeToastHelper
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** W2 § 5.5: a page of our host the app can't open goes to a browser named by its package, never back to the app. */
class OwnLinkBrowserTest : RobolectricTest() {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val url = "https://spiral.md/join/abc"

    private fun installBrowser(packageName: String = "org.browser") {
        val packageManager = shadowOf(context.packageManager)
        val info = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
            this.packageName = packageName
            name = "Main"
        }
        }
        packageManager.addResolveInfoForIntent(Intent(Intent.ACTION_VIEW, "http://".toUri()), info)
        val service = ComponentName(packageName, "Tabs")
        packageManager.addServiceIfNotPresent(service)
        packageManager.addIntentFilterForService(service, IntentFilter(CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION))
    }

    @Test
    fun `a browser with Custom Tabs is named by its package`() {
        installBrowser()
        val intent = browserIntent(context, url)
        assertThat(intent.`package`).isEqualTo("org.browser")
        assertThat(intent.dataString).isEqualTo(url)
        assertThat(intent.selector).isNull()
    }

    @Test
    fun `without one, the system's browser is chosen by its category`() {
        val intent = browserIntent(context, url)
        assertThat(intent.`package`).isNull()
        assertThat(intent.dataString).isEqualTo(url)
        assertThat(intent.selector?.action).isEqualTo(Intent.ACTION_MAIN)
        assertThat(intent.selector?.categories).containsExactly(Intent.CATEGORY_APP_BROWSER)
    }

    @Test
    fun `it never names the app itself`() {
        for (intent in listOf(browserIntent(context, url), installBrowser().let { browserIntent(context, url) })) {
            assertThat(intent.`package`).isNotEqualTo(context.packageName)
            assertThat(intent.component).isNull()
        }
    }

    @Test
    fun `with no browser at all, a toast says so`() {
        shadowOf(context).checkActivities(true)
        val toasts = FakeToastHelper()
        DefaultOwnLinkBrowser(context, toasts).open(url)
        assertThat(toasts.shownToasts).containsExactly(R.string.error_no_compatible_app_found)
    }

    @Test
    fun `with a browser, the page opens there, in a new task`() {
        installBrowser()
        DefaultOwnLinkBrowser(context, FakeToastHelper()).open(url)
        val started = shadowOf(context).nextStartedActivity
        assertThat(started.`package`).isEqualTo("org.browser")
        assertThat(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isNotEqualTo(0)
    }
}
