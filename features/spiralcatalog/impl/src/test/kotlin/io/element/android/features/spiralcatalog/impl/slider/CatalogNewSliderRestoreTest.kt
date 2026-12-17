/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.slider

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** Back on the catalogue, the «New» slider starts on the card its pager kept, and carries on as before: nobody touched it. */
class CatalogNewSliderRestoreTest {
    @Test
    fun `it starts on the kept card and keeps its five seconds`() {
        val model = CatalogNewSliderModel(listOf("a", "b", "c"), startId = "b").apply {
            isResumed = true
            isScrolledIntoView = true
        }

        assertThat(model.currentId).isEqualTo("b")
        assertThat(model.schedule?.delay).isEqualTo(5.seconds)
    }

    @Test
    fun `a kept card that is gone starts on the first`() {
        assertThat(CatalogNewSliderModel(listOf("a", "b"), startId = "gone").currentId).isEqualTo("a")
    }
}
