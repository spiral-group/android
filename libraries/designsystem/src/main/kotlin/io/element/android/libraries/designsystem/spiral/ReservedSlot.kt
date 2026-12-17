/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlinx.collections.immutable.ImmutableList

/**
 * The first of [candidates], at the height of the tallest of them all: a slot whose content a read or an answer still decides holds the
 * larger of its possible heights, so that nothing around it moves whichever comes (W10 § 1 rule 3; room details, an agent's
 * verification, the feed's notification settings). The others are measured only: never placed, drawn, tapped or read.
 */
@Composable
fun ReservedSlot(candidates: ImmutableList<@Composable () -> Unit>, modifier: Modifier = Modifier) {
    SubcomposeLayout(modifier) { constraints ->
        val loose = constraints.copy(minHeight = 0)
        val measured = candidates.mapIndexed { index, content ->
            subcompose(index) {
                Column(Modifier.fillMaxWidth().then(if (index == 0) Modifier else Modifier.clearAndSetSemantics {})) { content() }
            }.map { it.measure(loose) }
        }
        val height = measured.maxOfOrNull { list -> list.maxOfOrNull { it.height } ?: 0 } ?: 0
        layout(constraints.maxWidth, height) {
            measured.firstOrNull()?.forEach { it.place(0, 0) }
        }
    }
}
