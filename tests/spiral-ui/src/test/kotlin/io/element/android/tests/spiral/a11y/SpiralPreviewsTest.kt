/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.spiral.a11y

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Which previews [SpiralA11yTest] checks: every day preview of `:tests:spiral-ui`, Element's too, each under a key of its own; and
 * which of them are Spiral's, whose findings are fixed rather than listed with Element's.
 */
class SpiralPreviewsTest {
    @Test
    fun `an Element preview is checked too`() {
        val functions = SpiralPreviews.byKey.values.map { it.methodName }.toSet()
        assertThat(functions).contains("ShowLocationViewPreview")
    }

    @Test
    fun `every day preview the scanner finds is checked, each under a key of its own, unless skipped`() {
        val skipped = SpiralPreviews.candidates.count { (key, p) -> SkippedPreviews.all.any { it.matches(key, p) } }
        assertThat(SpiralPreviews.candidates.size).isEqualTo(SpiralPreviews.scanned.size)
        assertThat(SpiralPreviews.byKey.size).isEqualTo(SpiralPreviews.scanned.size - skipped)
    }

    @Test
    fun `a preview of Spiral's is Spiral's and one of Element's isn't`() {
        val byFunction = SpiralPreviews.candidates.values.groupBy { it.methodName }
        assertThat(byFunction.getValue("AgentsTabViewPreview").all { SpiralPreviews.isSpirals(it) }).isTrue()
        assertThat(byFunction.getValue("ShowLocationViewPreview").none { SpiralPreviews.isSpirals(it) }).isTrue()
    }

    @Test
    fun `a preview declared in a file of Spiral's is checked whatever its name`() {
        val functions = SpiralPreviews.byKey.values.map { it.methodName }.toSet()
        assertThat(functions).containsAtLeast("AgentsTabViewPreview", "AiConsentViewPreview", "AssistantJoinViewPreview")
    }

    @Test
    fun `every file of Spiral's with a preview yields a checked preview`() {
        val annotated = Regex("""@(Preview\w*|PreviewsDayNight)\b[^\n]*\n(\s*@[^\n]*\n)*\s*(internal |public )?fun """)
        val withPreviews = SpiralSources.files.filterValues { annotated.containsMatchIn(it) }.keys
        val checked = SpiralPreviews.candidates.values.map { it.declaringClass }.toSet()
        assertThat(withPreviews - checked).isEmpty()
    }

    @Test
    fun `a file made from Element's in a spiral package is Spiral's`() {
        assertThat(SpiralSources.fileClasses).contains("io.element.android.features.roomdetails.impl.spiral.RoomDetailsRowsKt")
        assertThat(SpiralPreviews.byKey.values.map { it.methodName }).contains("AgentsItemPreview")
    }

    @Test
    fun `an Element file Spiral changed in place is Spiral's`() {
        // RoomSummaryRow carries an AGENT-PLATFORM line; TimelineItemEventRow too; both differ from the upstream tag
        assertThat(SpiralSources.fileClasses).containsAtLeast(
            "io.element.android.features.home.impl.components.RoomSummaryRowKt",
            "io.element.android.features.messages.impl.timeline.components.TimelineItemEventRowKt",
        )
    }

    @Test
    fun `a file that differs from the upstream tag without a mark is Spiral's`() {
        val changed = SpiralSources.changedFromUpstream
        assertThat(changed).contains("features/home/impl/src/main/kotlin/io/element/android/features/home/impl/components/RoomSummaryRow.kt")
        assertThat(changed).doesNotContain("features/location/impl/src/main/kotlin/io/element/android/features/location/impl/show/ShowLocationView.kt")
    }

    @Test
    fun `a file of upstream's is not Spiral's`() {
        assertThat(SpiralSources.fileClasses).contains("io.element.android.features.agents.impl.tab.AgentsTabViewKt")
        assertThat(SpiralSources.fileClasses).doesNotContain("io.element.android.features.location.impl.show.ShowLocationViewKt")
    }
}
