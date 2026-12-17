/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.spiral.a11y

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Every known failure is well formed and names a case [SpiralA11yTest] still runs: a preview that exists, at a scale it is checked at. */
class SpiralA11yKnownFailuresTest {
    @Test
    fun `every known failure is well formed and names a case that runs`() {
        val problems = KnownFailure.all.mapNotNull { k ->
            val preview = SpiralPreviews.byKey[k.preview]
            when {
                k.problem != null -> "${k.problem}: ${k.line}"
                preview == null -> "no preview ${k.preview} any more: ${k.line}"
                k.fontScale !in SpiralPreviews.fontScales(preview) -> "${k.preview} isn't checked at ${k.fontScale}: ${k.line}"
                else -> null
            }
        }
        assertThat(problems).isEmpty()
    }

    @Test
    fun `a known failure of Element's names an Element preview, and Spiral's are in Spiral's list`() {
        val problems = KnownFailure.all.mapNotNull { k ->
            val preview = SpiralPreviews.byKey[k.preview] ?: return@mapNotNull null
            when {
                k.isElements && SpiralPreviews.isSpirals(preview) -> "a Spiral preview in Element's list, fix it or list it in Spiral's: ${k.line}"
                !k.isElements && !SpiralPreviews.isSpirals(preview) -> "an Element preview in Spiral's list: ${k.line}"
                else -> null
            }
        }
        assertThat(problems).isEmpty()
    }

    @Test
    fun `every skipped preview has its reason and names a preview`() {
        val problems = SkippedPreviews.all.mapNotNull { skip ->
            when {
                skip.reason.isEmpty() -> "needs File.kt|function|reason: ${skip.function}"
                SpiralPreviews.candidates.none { (key, p) -> skip.matches(key, p) } -> "no preview ${skip.function} in ${skip.file} any more"
                else -> null
            }
        }
        assertThat(problems).isEmpty()
    }

    @Test
    fun `every stacked sample has its reason and names a preview that runs`() {
        val functions = SpiralPreviews.byKey.values.map { it.methodName }.toSet()
        val problems = StackedSamples.all.mapNotNull { (function, reason) ->
            when {
                reason.isEmpty() -> "needs function|reason: $function"
                function !in functions -> "no preview $function any more"
                else -> null
            }
        }
        assertThat(problems).isEmpty()
    }
}
