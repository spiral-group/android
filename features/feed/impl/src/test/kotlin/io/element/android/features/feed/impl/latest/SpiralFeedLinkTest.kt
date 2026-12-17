/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.latest

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.net.toUri
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.impl.components.FeedLinkRouting
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.features.feed.impl.components.aPreviewPost
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.androidutils.BuildConfig
import io.element.android.libraries.designsystem.utils.SafeUriHandler
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.test.permalink.FakePermalinkParser
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * W3 § 13a and W12 § 11.2: a post is someone else's text. Its links are http(s) only (`FeedLinks`), and they go through the app's
 * handler: a person link opens the app, anybody else's page its browser.
 */
@OptIn(ExperimentalTestApi::class)
class SpiralFeedLinkTest : RobolectricTest() {
    private val host = BuildConfig.SPIRAL_LINK_HOST
    private val scope = object : HomeTabScope {
        override val bottomBarPadding = PaddingValues()
        override val reselections = emptyFlow<Unit>()
        override fun open(route: HomeRoute) = Unit
    }

    @Test
    fun `a post's person link opens the app, a page somebody else's`() {
        assertThat(open(linkHost = host)?.component?.className).isEqualTo(LAUNCHER)
        val page = open(linkHost = "example.org")
        assertThat(page?.component).isNull()
        assertThat(page?.dataString).isEqualTo("https://example.org/garden")
    }

    /** As the app's: a matrix.to person link is a person; anything else is no Matrix link. */
    private val matrixToParser = FakePermalinkParser { url ->
        if (url.startsWith(
                "https://matrix.to/#/@"
            )) {
                PermalinkData.UserLink(UserId(url.removePrefix("https://matrix.to/#/")))
            } else {
                PermalinkData.FallbackLink(url.toUri())
            }
    }

    // W12 § 9: the chat links' parser first, so that a matrix.to link opens in the app, not the browser

    @Test
    fun `a post's matrix_to link opens in the app through its page's routing, and no browser`() {
        val opened = mutableListOf<PermalinkData>()
        val routing = FeedLinkRouting(matrixToParser) { opened += it }
        val started = open(linkHost = "matrix.to", path = "#/@bob:matrix.org", routing = routing)
        assertThat(opened).containsExactly(PermalinkData.UserLink(UserId("@bob:matrix.org")))
        assertThat(started).isNull()
    }

    @Test
    fun `with the routing, a page somebody else's still opens its browser`() {
        val opened = mutableListOf<PermalinkData>()
        val routing = FeedLinkRouting(matrixToParser) { opened += it }
        val page = open(linkHost = "example.org", routing = routing)
        assertThat(opened).isEmpty()
        assertThat(page?.dataString).isEqualTo("https://example.org/garden")
    }

    private fun open(linkHost: String, path: String? = null, routing: FeedLinkRouting? = null): Intent? {
        var started: Intent? = null
        runAndroidComposeUiTest<ComponentActivity> {
            val activity = activity!!
            installApp(activity)
            val text = "Say hi to https://$host/@alice, notes on https://example.org/garden" + path?.let { ", and https://matrix.to/$it" }.orEmpty()
            val post = aPreviewPost(id = "p1", text = text)
            setContent {
                // The handler ElementThemeApp gives every activity
                CompositionLocalProvider(LocalUriHandler provides SafeUriHandler(activity)) {
                    SpiralFeedLatestView(
                        state = aFeedLatestState(pinned = null, posts = listOf(post), pages = ALL_PAGES),
                        scope = scope,
                        onOpen = {},
                        fixedNow = PREVIEW_NOW,
                        linkRouting = routing,
                    )
                }
            }
            onAllNodesWithTag(TestTags.spiralFeedPost.value).onFirst()
                .performCustomAction(activity.getString(SpiralStrings.a11y_feed_open_link, linkHost))
            started = shadowOf(activity).nextStartedActivity
        }
        return started
    }

    private fun installApp(activity: Activity) {
        val component = ComponentName(activity.packageName, LAUNCHER)
        val packageManager = shadowOf(activity.packageManager)
        packageManager.addActivityIfNotPresent(component)
        packageManager.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    private companion object {
        const val LAUNCHER = "the.app.MainActivity"
    }
}
