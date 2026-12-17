/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.androidutils.system

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Parcelable
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** Security baseline F4: a file of ours shared through the system sheet is never offered back to Spiral, which refuses it. */
class SpiralShareSheetTest : RobolectricTest() {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test
    fun `the chooser of a file of ours excludes our share activities and keeps the file and its grant`() {
        val ours = ComponentName(app.packageName, "x.y.MainActivity")
        val other = ComponentName("com.other.app", "com.other.app.ShareActivity")
        givenHandling(ours, other)
        val send = aSend()

        val chooser = createChooserWithoutSpiral(app, send)

        assertThat(chooser.action).isEqualTo(Intent.ACTION_CHOOSER)
        assertThat(IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)).isSameInstanceAs(send)
        assertThat(excluded(chooser)).containsExactly(ours)
    }

    @Test
    fun `with no activity of ours handling it nothing is excluded`() {
        givenHandling(ComponentName("com.other.app", "com.other.app.ShareActivity"))
        assertThat(excluded(createChooserWithoutSpiral(app, aSend()))).isEmpty()
    }

    private fun aSend() = Intent(Intent.ACTION_SEND)
        .setType("image/png")
        .putExtra(Intent.EXTRA_STREAM, "content://${app.packageName}.fileprovider/cache/x.png".toUri())
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    private fun excluded(chooser: Intent): List<Parcelable> =
        IntentCompat.getParcelableArrayExtra(chooser, Intent.EXTRA_EXCLUDE_COMPONENTS, ComponentName::class.java).orEmpty().toList()

    private fun givenHandling(vararg components: ComponentName) {
        shadowOf(app.packageManager).apply {
            components.forEach { component ->
                addActivityIfNotPresent(component)
                addIntentFilterForActivity(
                    component,
                    IntentFilter(Intent.ACTION_SEND).apply {
                        addCategory(Intent.CATEGORY_DEFAULT)
                        addDataType("*/*")
                    }
                )
            }
        }
    }
}
