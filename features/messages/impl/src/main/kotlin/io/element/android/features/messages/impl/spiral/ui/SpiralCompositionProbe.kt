/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.staticCompositionLocalOf

/** The parts of a timeline row whose compositions `RowStabilityTest` counts (A15 § 10.2). */
internal enum class RowPart { Row, SendInfo }

/**
 * Told each time a row's part composes, with the row's identifier. Only a test provides one, to prove that a receipt or a typing change
 * recomposes no row but the ones whose ticks change (A15 § 10.2, gate G7). Null in the app, where it costs one static read per composition.
 */
internal fun interface SpiralCompositionProbe {
    fun onCompose(part: RowPart, rowId: String)
}

internal val LocalSpiralCompositionProbe = staticCompositionLocalOf<SpiralCompositionProbe?> { null }

/** Never skipped: it reports the composition of the scope that calls it. */
@Composable
@NonRestartableComposable
internal fun ReportComposition(part: RowPart, rowId: String) {
    LocalSpiralCompositionProbe.current?.onCompose(part, rowId)
}
