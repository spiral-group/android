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
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.androidutils.BuildConfig
import io.element.android.libraries.androidutils.system.openGooglePlay
import io.element.android.libraries.androidutils.system.openUrlInExternalApp
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/**
 * W3 § 13a, at the choke point: a link from someone else's text never reaches the app's own entry points. Every link the app opens
 * passes `openUrlInExternalApp` or `openUrlInChromeCustomTab`; a caption's, a post's and `ClickableLinkText`'s come through
 * `SafeUriHandler`, which is `openUrlInExternalApp`.
 */
class ContentLinkTest : RobolectricTest() {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val host = BuildConfig.SPIRAL_LINK_HOST
    private val launcher by lazy { ComponentName(context.packageName, "the.app.MainActivity") }

    private fun installApp(on: Context = context) {
        val component = ComponentName(on.packageName, launcher.className)
        val packageManager = shadowOf(on.packageManager)
        packageManager.addActivityIfNotPresent(component)
        packageManager.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        // The sign-in's answer, under a scheme without our prefix: only the manifest says it is ours
        packageManager.addIntentFilterForActivity(
            component,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme(OTHER_OWN_SCHEME)
            },
        )
    }

    private fun installBrowser() {
        val info = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = BROWSER
                name = "Main"
            }
        }
        shadowOf(context.packageManager).addResolveInfoForIntent(Intent(Intent.ACTION_VIEW, "https://example.org".toUri()), info)
    }

    private fun started(): Intent? = shadowOf(context).nextStartedActivity

    private fun assertGoesNowhere(urls: List<String>) {
        installApp()
        for (url in urls) {
            context.openUrlInExternalApp(url)
            assertWithMessage(url).that(started()).isNull()
        }
    }

    @Test
    fun `an answer in our own scheme goes nowhere`() = assertGoesNowhere(
        listOf(
            "spiral://phrase-changed?result=changed",
            "SPIRAL://phrase-changed?result=changed",
            "spiral:///catalog/",
            "spiral:@alice",
            // Not the invitation's authority: user info before it
            "spiral://x@join/Qz8Hf72Kd91",
        ),
    )

    @Test
    fun `the sign-in's answer goes nowhere, by our prefix or by the manifest`() = assertGoesNowhere(
        listOf(
            "md.spiral:/?code=x&state=y",
            "md.spiral.dev:/?code=x&state=y",
            "MD.SPIRAL.STAGING://callback?code=x",
            "$OTHER_OWN_SCHEME:/?code=x&state=y",
        ),
    )

    @Test
    fun `every intent and android-app link goes nowhere, whatever it names`() = assertGoesNowhere(
        listOf(
            "intent://phrase-changed#Intent;scheme=spiral;end",
            "intent:spiral://phrase-changed?result=changed#Intent;end",
            "intent://phrase-changed#Intent;scheme=%73piral;end",
            "intent://x#Intent;scheme=https;scheme=spiral;end",
            "intent://x#Intent;scheme=https;end#Intent;scheme=spiral;end",
            "intent://x#Intent;package=md.spiral;end",
            "intent://example.org#Intent;scheme=https;package=com.android.chrome;end",
            "INTENT://example.org#Intent;scheme=https;end",
            "android-app://md.spiral/spiral/phrase-changed",
            "android-app://com.android.chrome/https/example.org",
        ),
    )

    @Test
    fun `tabs, newlines and other controls are read as a browser reads them`() = assertGoesNowhere(
        listOf(
            "spi\tral://phrase-changed?result=changed",
            "spi\nral://phrase-changed?result=changed",
            "in\r\ntent://x#Intent;scheme=spiral;end",
            "\u0000intent://x#Intent;scheme=spiral;end",
            "  android-app://md.spiral/spiral/phrase-changed",
            "md.\u001fspiral:/?code=x",
        ),
    )

    @Test
    fun `a person or invite link from someone else's text still opens its screen`() {
        installApp()
        val urls = listOf(
            "spiral:///@alice" to "spiral:///@alice",
            "https://$host/@alice" to "https://$host/@alice",
            "spiral://join/Qz8Hf72Kd91" to "spiral://join/Qz8Hf72Kd91",
            "https://$host/join/Qz8Hf72Kd91" to "https://$host/join/Qz8Hf72Kd91",
            // A21 F3: the feed post has its page
            "https://$host/feed/$FEED_POST" to "https://$host/feed/$FEED_POST",
            "spiral:///feed/$FEED_POST" to "spiral:///feed/$FEED_POST",
            // An invitation is a place whatever its query says; the resolver reads the route, not the query
            "spiral://join/Qz8Hf72Kd91?result=changed" to "spiral://join/Qz8Hf72Kd91?result=changed",
            // The URL opened is the one judged
            "spi\tral:///@alice" to "spiral:///@alice",
        )
        for ((url, opened) in urls) {
            context.openUrlInExternalApp(url)
            val intent = started()
            assertWithMessage(url).that(intent?.component).isEqualTo(launcher)
            assertWithMessage(url).that(intent?.dataString).isEqualTo(opened)
            // Tapped inside the app: the page opens over where the person is
            assertWithMessage(url).that(intent?.getBooleanExtra(OwnLinkIntent.EXTRA_FROM_INSIDE, false)).isTrue()
        }
    }

    @Test
    fun `somebody else's link opens as before`() {
        installApp()
        installBrowser()
        for (url in listOf("https://example.org/page", "mailto:alice@example.org", "geo:0,0?q=x")) {
            context.openUrlInExternalApp(url)
            val intent = started()
            assertWithMessage(url).that(intent?.dataString).isEqualTo(url)
            assertWithMessage(url).that(intent?.component).isNull()
        }
    }

    @Test
    fun `the app's own buttons still open what they did`() {
        installApp()
        installBrowser()
        context.openGooglePlay("md.spiral")
        assertThat(started()?.dataString).isEqualTo("market://details?id=md.spiral")
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        installApp(activity)
        activity.openUrlInChromeCustomTab(session = null, darkTheme = false, url = "https://example.org/terms")
        assertThat(shadowOf(activity).nextStartedActivity?.dataString).isEqualTo("https://example.org/terms")
    }

    @Test
    fun `a Custom Tab of someone else's link follows the same rule`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        installApp(activity)
        for (url in listOf("spiral://phrase-changed?result=changed", "intent:spiral://phrase-changed#Intent;end", "md.spiral:/?code=x")) {
            activity.openUrlInChromeCustomTab(session = null, darkTheme = false, url = url)
            assertWithMessage(url).that(shadowOf(activity).nextStartedActivity).isNull()
        }
        activity.openUrlInChromeCustomTab(session = null, darkTheme = false, url = "spiral:///@alice")
        assertThat(shadowOf(activity).nextStartedActivity?.component?.className).isEqualTo(launcher.className)
    }

    private companion object {
        const val BROWSER = "org.browser"
        const val OTHER_OWN_SCHEME = "io.element.android"
        const val FEED_POST = "0f8fad5b-d9cb-469f-a165-70867728950e"
    }
}
