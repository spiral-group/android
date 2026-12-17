/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.spiral.screenshot

import androidx.collection.SparseArrayCompat
import androidx.compose.ui.unit.fontscaling.FontScaleConverter
import androidx.compose.ui.unit.fontscaling.FontScaleConverterFactory

/**
 * Compose keeps every font scale converter it makes in one static table, and makes a scale it hasn't got by interpolating
 * between the nearest two it has, or straight when it has none above. So what an earlier case drew decides a later one: after a
 * case at 4.0 (the 200 % variant of a preview at 2) the next case's 2.6 became a curve between 2.0 and 4.0 instead of a straight
 * 2.6, and `SpiralSettingsRootViewLargeFont_W320` drew 10 px differently alone than inside the full run. Every case starts from
 * Compose's own tables, so a picture is the same whatever ran before it in the JVM.
 */
internal object FontScales {
    /** The scales Compose's table starts with (Android 14's non-linear font scaling), as keys: the scale times 100. */
    val builtInKeys = listOf(115, 130, 150, 180, 200)

    /** Compose's table as it is before any case draws: the first touch is [Cases.all]'s, before any test runs. */
    private val builtIn: SparseArrayCompat<FontScaleConverter> = FontScaleConverterFactory.sLookupTables.clone().also { checkBuiltIn(it.keys()) }

    /** Refuses a table whose scales aren't exactly [builtInKeys]: one Compose added would be dropped by [reset], one it removed missed. */
    fun checkBuiltIn(keys: List<Int>) {
        check(keys == builtInKeys) {
            "Compose's font scale tables are ${keys.map { it / 100f }}, not ${builtInKeys.map { it / 100f }}: update FontScales.builtInKeys"
        }
    }

    /** Forgets the scales earlier cases made. */
    fun reset() {
        FontScaleConverterFactory.sLookupTables = builtIn.clone()
    }

    /** The scales Compose has a table for now, as keys. */
    fun keys(): List<Int> = FontScaleConverterFactory.sLookupTables.keys()

    private fun SparseArrayCompat<FontScaleConverter>.keys() = List(size()) { keyAt(it) }
}
