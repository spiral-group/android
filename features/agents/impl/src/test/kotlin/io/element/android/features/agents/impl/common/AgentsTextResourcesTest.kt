/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.rules.ActivityActionText
import io.element.android.libraries.agents.api.rules.ActivityReasonText
import io.element.android.libraries.agents.api.rules.ApprovalAlert
import io.element.android.libraries.agents.api.rules.ApprovalCardText
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** Each rule's entry reads the words of its own key, not a neighbour's. */
class AgentsTextResourcesTest : RobolectricTest() {
    private val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources

    private fun name(res: Int) = resources.getResourceEntryName(res)

    @Test
    fun `every activity action reads its key`() {
        ActivityActionText.entries.forEach { assertThat(name(it.res())).isEqualTo(it.key) }
    }

    @Test
    fun `every activity reason reads its key`() {
        ActivityReasonText.entries.forEach { assertThat(name(it.res())).isEqualTo(it.key) }
    }

    @Test
    fun `every reason a card asks reads its key`() {
        ApprovalCardText.entries.forEach { assertThat(name(it.res())).isEqualTo(it.key) }
    }

    @Test
    fun `every alert's title reads its key`() {
        ApprovalAlert.entries.forEach { alert ->
            assertThat(alert.titleRes()?.let(::name)).isEqualTo(alert.titleKey)
        }
    }
}
