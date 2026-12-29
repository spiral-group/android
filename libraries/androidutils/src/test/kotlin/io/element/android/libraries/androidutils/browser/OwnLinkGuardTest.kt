/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.androidutils.browser

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.provider.Browser
import androidx.browser.customtabs.CustomTabsService
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.androidutils.BuildConfig
import io.element.android.libraries.androidutils.R
import io.element.android.libraries.androidutils.system.openUrlInExternalApp
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.libraries.spirallinks.SpiralRoute
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

/** W2, §§ 5.5, 5.6 and 9.2: what a link tapped inside the app opens. */
class OwnLinkGuardTest : RobolectricTest() {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val links = SpiralLinks("spiral.md")
    private val buildHost = BuildConfig.SPIRAL_LINK_HOST

    private val launcher by lazy { ComponentName(context.packageName, "the.app.MainActivity") }

    private fun installApp() {
        val packageManager = shadowOf(context.packageManager)
        packageManager.addActivityIfNotPresent(launcher)
        packageManager.addIntentFilterForActivity(
            launcher,
            IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
        )
    }

    private fun installBrowser(packageName: String = BROWSER, hasCustomTabs: Boolean = true) {
        val packageManager = shadowOf(context.packageManager)
        val info = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                this.packageName = packageName
                name = "Main"
            }
        }
        packageManager.addResolveInfoForIntent(Intent(Intent.ACTION_VIEW, "http://".toUri()), info)
        if (!hasCustomTabs) return
        val service = ComponentName(packageName, "Tabs")
        packageManager.addServiceIfNotPresent(service)
        packageManager.addIntentFilterForService(service, IntentFilter(CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION))
    }

    private fun started(): Intent? = shadowOf(context).nextStartedActivity

    @Test
    fun `every kind has a screen, the catalogue's template too (I7 row 23)`() {
        assertThat(OwnLinkKinds.hasScreen(SpiralRoute.User("@alice:spiral.md"))).isTrue()
        assertThat(OwnLinkKinds.hasScreen(SpiralRoute.Room("!abc:spiral.md"))).isTrue()
        assertThat(OwnLinkKinds.hasScreen(SpiralRoute.RoomAlias("#general:spiral.md"))).isTrue()
        assertThat(OwnLinkKinds.hasScreen(SpiralRoute.Event("!abc:spiral.md", "\$event"))).isTrue()
        assertThat(OwnLinkKinds.hasScreen(SpiralRoute.Invite("Qz8Hf72Kd91"))).isTrue()
        assertThat(OwnLinkKinds.hasScreen(SpiralRoute.FeedPost(FEED_POST))).isTrue()
        // I7c adds it, with its line of the manifest
        assertThat(OwnLinkKinds.hasScreen(SpiralRoute.CatalogTemplate("poll"))).isTrue()
    }

    @Test
    fun `an own link with a screen goes to the app by its component`() {
        installApp()
        installBrowser()
        val urls = listOf(
            "https://spiral.md/@alice",
            // Forms the parser takes and the intent filters don't
            "https://spiral.md//@alice",
            "HTTPS://SPIRAL.MD/@alice",
            "spiral:///@alice",
            "SPIRAL:///@a",
            "https://spiral.md/c/general",
            "https://spiral.md/!PGBmctdJNFwoAOHtvM",
            "https://spiral.md/!PGBmctdJNFwoAOHtvM/\$WUzJ-abZT4jooldYohZlI8ueLnHGrng5De38aiOg31M",
            "https://spiral.md/join/Qz8Hf72Kd91",
            "spiral://join/Qz8Hf72Kd91",
            "https://spiral.md/feed/$FEED_POST",
            // I7c: a catalogue template tapped in a chat opens the room picker, not the site
            "https://spiral.md/catalog/poll",
        )
        for (url in urls) {
            assertThat(openOwnLink(context, url, links)).isTrue()
            val intent = started()
            assertThat(intent?.component).isEqualTo(launcher)
            assertThat(intent?.action).isEqualTo(Intent.ACTION_VIEW)
            // Tapped inside: a page opens over where the person is
            assertThat(intent?.getBooleanExtra(OwnLinkIntent.EXTRA_FROM_INSIDE, false)).isTrue()
            assertThat(intent?.dataString).isEqualTo(url)
            assertThat(intent!!.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isNotEqualTo(0)
        }
    }

    @Test
    fun `a spiral link of any shape goes to the app, which decides`() {
        installApp()
        for (url in listOf("spiral:///catalog/poll", "spiral:///feed/$FEED_POST", "spiral://phrase-changed?result=changed", "spiral:///@UPPER")) {
            assertThat(openOwnLink(context, url, links)).isTrue()
            assertThat(started()?.component).isEqualTo(launcher)
        }
    }

    @Test
    fun `a page of our host the parser refuses never comes back to the app`() {
        installApp()
        installBrowser()
        // What the filters claim and the parser refuses, and pages the filters leave alone
        val urls = listOf(
            "https://spiral.md/@UPPER",
            "https://spiral.md/join/abc",
            "https://spiral.md/c/a/b",
            "https://spiral.md/",
            "https://spiral.md/auth/x",
            "https://spiral.md/oidc/login",
            "https://spiral.md/brand/privacy",
            // The way back of the page that adds a phone number is read from outside the app only: tapped in a chat it would send somebody's code
            "https://spiral.md/phone/linked#code=${"a".repeat(43)}&nonce=${"b".repeat(43)}",
            "https://spiral.md/catalog/",
        )
        for (url in urls) {
            assertThat(openOwnLink(context, url, links)).isTrue()
            val intent = started()
            assertThat(intent?.`package`).isEqualTo(BROWSER)
            assertThat(intent?.component).isNull()
        }
    }

    @Test
    fun `a browser without Custom Tabs is chosen by its category, never by our component`() {
        installApp()
        installBrowser(hasCustomTabs = false)
        assertThat(openOwnLink(context, "https://spiral.md/brand/privacy", links)).isTrue()
        val intent = started()!!
        assertThat(intent.`package`).isNull()
        assertThat(intent.component).isNull()
        assertThat(intent.dataString).isEqualTo("https://spiral.md/brand/privacy")
        assertThat(intent.selector?.action).isEqualTo(Intent.ACTION_MAIN)
        assertThat(intent.selector?.categories).containsExactly(Intent.CATEGORY_APP_BROWSER)
        assertThat(intent.selector?.component).isNull()
    }

    @Test
    fun `with no browser at all, a toast says so and nothing loops`() {
        installApp()
        shadowOf(context).checkActivities(true)
        assertThat(openOwnLink(context, "https://spiral.md/join/abc", links)).isTrue()
        assertThat(started()).isNull()
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(context.getString(R.string.error_no_compatible_app_found))
    }

    @Test
    fun `somebody else's link is not the guard's`() {
        installApp()
        val urls = listOf(
            "https://example.org/@alice",
            "https://matrix.to/#/@alice:spiral.md",
            "https://other.spiral.md/@alice",
            "http://spiral.md/@alice",
            "https://evil.example\\@spiral.md/@alice",
            "mailto:alice@spiral.md",
        )
        for (url in urls) {
            assertThat(openOwnLink(context, url, links)).isFalse()
            assertThat(started()).isNull()
        }
    }

    @Test
    fun `openUrlInExternalApp sends the build's own link to the app and the rest as before`() {
        installApp()
        installBrowser()
        context.openUrlInExternalApp("https://$buildHost/@alice")
        assertThat(started()?.component).isEqualTo(launcher)
        context.openUrlInExternalApp("https://$buildHost/brand/privacy")
        assertThat(started()?.`package`).isEqualTo(BROWSER)
        context.openUrlInExternalApp("https://example.org/@alice")
        val foreign = started()
        assertThat(foreign?.component).isNull()
        assertThat(foreign?.`package`).isNull()
        assertThat(foreign?.dataString).isEqualTo("https://example.org/@alice")
    }

    @Test
    fun `a Custom Tab of our own page keeps its look and is pinned to the browser`() {
        installBrowser()
        val activity = activity()
        activity.openUrlInChromeCustomTab(session = null, darkTheme = true, url = "https://$buildHost/auth/x")
        val intent = shadowOf(activity).nextStartedActivity
        assertThat(intent.`package`).isEqualTo(BROWSER)
        assertThat(intent.component).isNull()
        assertThat(intent.getBundleExtra(Browser.EXTRA_HEADERS)?.getString("Accept-Language")).isNotEmpty()
        assertThat(intent.hasExtra("androidx.browser.customtabs.extra.COLOR_SCHEME")).isTrue()
    }

    @Test
    fun `a Custom Tab of an own link with a screen goes to the app instead`() {
        val activity = activity()
        installApp(activity)
        activity.openUrlInChromeCustomTab(session = null, darkTheme = false, url = "https://$buildHost/@alice")
        assertThat(shadowOf(activity).nextStartedActivity.component).isEqualTo(ComponentName(activity.packageName, launcher.className))
    }

    @Test
    fun `a Custom Tab of somebody else's page names no browser, as upstream`() {
        installBrowser()
        val activity = activity()
        activity.openUrlInChromeCustomTab(session = null, darkTheme = false, url = "https://example.org/terms")
        val intent = shadowOf(activity).nextStartedActivity
        assertThat(intent.`package`).isNull()
        assertThat(intent.getBundleExtra(Browser.EXTRA_HEADERS)).isNotNull()
    }

    @Test
    fun `a Custom Tab of our own page without any browser ends in a toast, not a loop`() {
        val activity = activity()
        shadowOf(context).checkActivities(true)
        activity.openUrlInChromeCustomTab(session = null, darkTheme = false, url = "https://$buildHost/auth/x")
        assertThat(shadowOf(activity).nextStartedActivity).isNull()
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(context.getString(R.string.error_no_compatible_app_found))
    }

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    private fun installApp(other: Context) {
        val component = ComponentName(other.packageName, launcher.className)
        val packageManager = shadowOf(other.packageManager)
        packageManager.addActivityIfNotPresent(component)
        packageManager.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    private companion object {
        const val BROWSER = "org.browser"
        const val FEED_POST = "0f8fad5b-d9cb-469f-a165-70867728950e"
    }
}
