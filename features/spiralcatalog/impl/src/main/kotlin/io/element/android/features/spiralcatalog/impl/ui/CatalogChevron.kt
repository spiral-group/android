/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.Icon

/**
 * «›» after «All N» and «Try it»: forward in the reading direction, so it points left in a right-to-left language. Compound's chevron
 * mirrors itself (autoMirrored): a flip of ours would turn it back.
 */
@Composable
fun CatalogChevron(tint: Color, size: Dp, modifier: Modifier = Modifier) {
    Icon(
        imageVector = CompoundIcons.ChevronRight(),
        contentDescription = null,
        tint = tint,
        modifier = modifier.size(size),
    )
}
