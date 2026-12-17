/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text

/**
 * The page's agent action, as Element's large button looks, whose words wrap rather than cut: «Fill it in with the agent» and «Setting up
 * your agent…» are long at large text sizes, and Element's buttons keep one line (iOS's wrap). [isPrimary] is the filled kind, else the
 * outlined one.
 */
@Composable
internal fun CatalogActionButton(
    text: String,
    onClick: () -> Unit,
    isPrimary: Boolean,
    modifier: Modifier = Modifier,
    icon: Painter? = null,
    enabled: Boolean = true,
    showProgress: Boolean = false,
) {
    val content = when {
        !enabled -> ElementTheme.colors.textDisabled
        isPrimary -> ElementTheme.colors.textOnSolidPrimary
        else -> ElementTheme.colors.textPrimary
    }
    val shape = Modifier
        .heightIn(min = 48.dp)
        .clip(CircleShape)
        .then(
            when {
                isPrimary -> Modifier.background(if (enabled) ElementTheme.colors.bgActionPrimaryRest else ElementTheme.colors.bgActionPrimaryDisabled)
                else -> Modifier.border(1.dp, if (enabled) ElementTheme.colors.borderInteractiveSecondary else ElementTheme.colors.borderDisabled, CircleShape)
            }
        )
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .then(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        when {
            showProgress -> CircularProgressIndicator(color = content, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            icon != null -> Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
        }
        Text(text = text, style = ElementTheme.typography.fontBodyLgMedium, color = content, textAlign = TextAlign.Center)
    }
}
