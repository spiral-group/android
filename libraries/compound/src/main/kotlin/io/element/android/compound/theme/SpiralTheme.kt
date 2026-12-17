/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.compound.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import io.element.android.compound.tokens.spiral.generated.SpiralColors
import io.element.android.compound.tokens.spiral.generated.spiralColorsDark
import io.element.android.compound.tokens.spiral.generated.spiralColorsLight

/** Spiral's own colours in the current theme: the roles Compound has no token for. */
val ElementTheme.spiralColors: SpiralColors
    @Composable
    @ReadOnlyComposable
    get() = if (isLightTheme) spiralColorsLight else spiralColorsDark
