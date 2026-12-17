/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.buildAnnotatedString
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.utils.SafeUriHandler
import io.element.android.libraries.htmlrenderer.api.DocumentNode
import io.element.android.libraries.htmlrenderer.api.HtmlMessageParser.Companion.LINK_ANNOTATION_TAG
import io.element.android.libraries.htmlrenderer.api.ParagraphNode
import io.element.android.libraries.mediaviewer.impl.viewer.aMediaViewerPageData
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** W3 § 13a: a caption is someone else's text. Its link goes through the app's handler, which never hands an answer back to the app. */
@OptIn(ExperimentalTestApi::class)
class MediaViewerCaptionLinkTest : RobolectricTest() {
    @Test
    fun `a caption's link to an answer of ours goes nowhere, a person link opens the app`() {
        assertThat(tap("spiral://phrase-changed?result=changed")).isNull()
        assertThat(tap("md.spiral:/?code=x&state=y")).isNull()
        assertThat(tap("spiral:///@alice")?.component?.className).isEqualTo(LAUNCHER)
    }

    private fun tap(url: String): Intent? {
        var started: Intent? = null
        runAndroidComposeUiTest<ComponentActivity> {
            val activity = activity!!
            installApp(activity)
            setContent {
                // The handler ElementThemeApp gives every activity
                CompositionLocalProvider(LocalUriHandler provides SafeUriHandler(activity)) {
                    MediaViewerBottomChrome(
                        page = aMediaViewerPageData(captionTree = caption(url)),
                        controls = MediaViewerControls.NONE,
                        thumbnails = persistentListOf(),
                        currentPagerKey = null,
                        position = null,
                        currentUserId = null,
                        onThumbnailClick = {},
                        onShare = {},
                        onReply = {},
                        onForward = {},
                        onInfo = {},
                        onHeightChange = {},
                    )
                }
            }
            onNodeWithText(TEXT).performTouchInput { click(percentOffset(0.15f, 0.5f)) }
            started = shadowOf(activity).nextStartedActivity
        }
        return started
    }

    private fun caption(url: String) = DocumentNode(
        persistentListOf(
            ParagraphNode(
                buildAnnotatedString {
                    pushStringAnnotation(LINK_ANNOTATION_TAG, url)
                    append(TEXT)
                    pop()
                },
            ),
        ),
    )

    private fun installApp(activity: Activity) {
        val component = ComponentName(activity.packageName, LAUNCHER)
        val packageManager = shadowOf(activity.packageManager)
        packageManager.addActivityIfNotPresent(component)
        packageManager.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    private companion object {
        const val TEXT = "Tap here to see what the link opens"
        const val LAUNCHER = "the.app.MainActivity"
    }
}
