/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl.closed

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Text

/**
 * A large button of the closed app, the width of the page. It looks as Element's `Button` and `TextButton` do, but its words wrap: theirs
 * keep one line and cut the longer ones of this screen at 200 %. With [isText] it is words alone, without the filled shape;
 * while [isWaiting] it shows the progress and takes no tap.
 */
@Composable
internal fun AgeClosedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isText: Boolean = false,
    isWaiting: Boolean = false,
    textColor: Color = ElementTheme.colors.textPrimary,
) {
    Button(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        enabled = !isWaiting,
        shape = CircleShape,
        colors = if (isText) {
            ButtonDefaults.textButtonColors(contentColor = textColor, disabledContentColor = ElementTheme.colors.textDisabled)
        } else {
            ButtonDefaults.filledTonalButtonColors(
                containerColor = ElementTheme.materialColors.primary,
                contentColor = ElementTheme.materialColors.onPrimary,
                disabledContainerColor = ElementTheme.colors.bgActionPrimaryDisabled,
                disabledContentColor = ElementTheme.colors.textOnSolidPrimary,
            )
        },
        elevation = null,
        contentPadding = PaddingValues(horizontal = if (isText) 16.dp else 32.dp, vertical = 13.dp),
    ) {
        if (isWaiting) {
            CircularProgressIndicator(
                modifier = Modifier
                    .progressSemantics()
                    .size(20.dp),
                color = LocalContentColor.current,
                strokeWidth = 2.dp,
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(text = text, style = ElementTheme.typography.fontBodyLgMedium, textAlign = TextAlign.Center)
    }
}
