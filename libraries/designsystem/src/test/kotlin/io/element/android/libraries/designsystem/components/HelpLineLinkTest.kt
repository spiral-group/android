/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.components

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** The words as a message draws them: `HelpLinesTest` has the rule itself. */
class HelpLineLinkTest : RobolectricTest() {
    @Test
    fun `a help line in brackets or quotes is drawn as a link`() {
        assertThat(drawnLinks("Lifeline (988), Lifeline Ukraine «0 800 21 01 60»")).containsExactly("tel:988", "tel:0800210160").inOrder()
    }

    @Test
    fun `a domain in a person's id is still no link`() {
        assertThat(drawnLinks("@olena:example.com wrote to findahelpline.com")).containsExactly("http://findahelpline.com")
    }

    private fun drawnLinks(text: String): List<String> {
        val linked = AnnotatedString(text).linkify(SpanStyle())
        return linked.getStringAnnotations(0, linked.length).sortedBy { it.start }.map { it.item }
    }
}
