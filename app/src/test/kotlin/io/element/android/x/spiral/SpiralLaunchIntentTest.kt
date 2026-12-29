/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

class SpiralLaunchIntentTest : RobolectricTest() {
    @Test
    fun `the intent of a launch is routed once`() {
        val launchIntent = SpiralLaunchIntent(isRecreated = false)
        assertThat(launchIntent.consume()).isTrue()
        assertThat(launchIntent.consume()).isFalse()
    }

    @Test
    fun `a recreated activity does not route its launch again`() {
        assertThat(SpiralLaunchIntent(isRecreated = true).consume()).isFalse()
    }

    @Test
    fun `an intent that comes to a recreated activity before its first screen is routed once`() {
        val launchIntent = SpiralLaunchIntent(isRecreated = true)
        launchIntent.onNewIntent()
        assertThat(launchIntent.consume()).isTrue()
        assertThat(launchIntent.consume()).isFalse()
    }

    @Test
    fun `the way back of the phone page leaves no code with the activity, and any other intent stays`() {
        val links = SpiralLinks("spiral.md")
        val component = ComponentName("md.spiral.messenger", "MainActivity")
        val code = "Zk3aB_-9xKq0LmN1oPq2RsT3uVw4XyZ5aBc6DeF7gHi"
        val phone = Intent(Intent.ACTION_VIEW, Uri.parse("https://spiral.md/phone/linked#code=$code&nonce=$code")).setComponent(component)
        val kept = routedIntent(phone, links)
        assertThat(kept.dataString).isNull()
        assertThat(kept.action).isEqualTo(Intent.ACTION_MAIN)
        assertThat(kept.component).isEqualTo(component)
        val person = Intent(Intent.ACTION_VIEW, Uri.parse("https://spiral.md/@alice"))
        assertThat(routedIntent(person, links)).isSameInstanceAs(person)
    }
}
