/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import androidx.core.net.toUri
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

class SpiralIntentFactoryTest : RobolectricTest() {
    private val context = RuntimeEnvironment.getApplication()
    private val alice = SessionId("@alice:spiral.md")
    private val main = ComponentName(context, Activity::class.java)
    private val factory = SpiralIntentFactory(context) { sessionId, target ->
        Intent(Intent.ACTION_VIEW, "elementx://spiral/${sessionId.value}/$target".toUri()).setComponent(main)
    }

    @Test
    fun `a tap is an immutable, explicit intent on the main activity, one per notification`() {
        val approval = factory.create(alice, SpiralTarget.Approval("a1"), "spiral|${alice.value}|approval|a1")
        val other = factory.create(alice, SpiralTarget.Approval("a2"), "spiral|${alice.value}|approval|a2")
        val post = factory.create(alice, SpiralTarget.Post("p1"), "spiral|${alice.value}|feed|comment:c1")

        for (pending in listOf(approval, other, post)) {
            assertThat(pending.isImmutable).isTrue()
            assertThat(shadowOf(pending).isActivityIntent).isTrue()
            assertThat(shadowOf(pending).savedIntent.component).isEqualTo(main)
            assertThat(shadowOf(pending).savedIntent.action).isEqualTo(Intent.ACTION_VIEW)
        }
        assertThat(listOf(approval, other, post).map { shadowOf(it).requestCode }.toSet()).hasSize(3)
        assertThat(shadowOf(approval).savedIntent.data.toString()).isEqualTo("elementx://spiral/${alice.value}/${SpiralTarget.Approval("a1")}")
    }
}
