/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.ui.strings.CommonStrings

/** Beside what is shown: a read that failed, with Retry; while it [isReading], a turning circle over their place, which keeps its size. */
@Composable
internal fun RetryLine(isReading: Boolean, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            modifier = if (isReading) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(CommonStrings.error_unknown),
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = stringResource(CommonStrings.action_retry),
                onClick = onRetry,
                enabled = !isReading,
                size = ButtonSize.MediumLowPadding,
                colors = ButtonDefaults.textButtonColors(contentColor = ElementTheme.colors.textActionAccent),
            )
        }
        if (isReading) {
            val loading = stringResource(CommonStrings.common_loading)
            CircularProgressIndicator(modifier = Modifier.size(24.dp).semantics { contentDescription = loading }, strokeWidth = 2.dp)
        }
    }
}
