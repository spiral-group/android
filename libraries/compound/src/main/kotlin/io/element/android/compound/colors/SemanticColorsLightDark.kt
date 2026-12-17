/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.compound.colors

import io.element.android.compound.tokens.generated.SemanticColors
import io.element.android.compound.tokens.spiral.generated.spiralCompoundColorsDark as compoundColorsDark // AGENT-PLATFORM: Spiral's palette
import io.element.android.compound.tokens.spiral.generated.spiralCompoundColorsLight as compoundColorsLight // AGENT-PLATFORM: Spiral's palette

data class SemanticColorsLightDark(
    val light: SemanticColors,
    val dark: SemanticColors,
) {
    companion object {
        val default = SemanticColorsLightDark(
            light = compoundColorsLight,
            dark = compoundColorsDark,
        )
    }
}
