/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.components

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.utils.SafeUriHandler
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** W3 § 13a: a link in a `ClickableLinkText` goes through the app's handler, which never hands an answer of ours back to the app. */
@OptIn(ExperimentalTestApi::class)
class ClickableLinkTextLinkTest : RobolectricTest() {
    @Test
    fun `an answer of our own scheme goes nowhere, a person link opens the app`() {
        assertThat(tap("spiral://phrase-changed?result=changed")).isNull()
        assertThat(tap("intent:spiral://phrase-changed#Intent;end")).isNull()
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
                    ClickableLinkText(annotatedString = linkText(url), linkify = false)
                }
            }
            onNodeWithText(TEXT).performClick()
            started = shadowOf(activity).nextStartedActivity
        }
        return started
    }

    private fun linkText(url: String): AnnotatedString = buildAnnotatedString { withLink(LinkAnnotation.Url(url)) { append(TEXT) } }

    private fun installApp(activity: Activity) {
        val component = ComponentName(activity.packageName, LAUNCHER)
        val packageManager = shadowOf(activity.packageManager)
        packageManager.addActivityIfNotPresent(component)
        packageManager.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    private companion object {
        const val TEXT = "Tap here"
        const val LAUNCHER = "the.app.MainActivity"
    }
}
