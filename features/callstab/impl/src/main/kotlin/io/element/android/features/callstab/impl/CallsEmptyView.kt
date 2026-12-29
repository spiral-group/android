/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings

/**
 * No rows, centred, and it scrolls when it doesn't fit.
 *
 * @param reason what is known of why there are none.
 * @param onFindSomeoneClick to Contacts; null while there is none.
 * @param contentPadding the floating bar's space, and the insets.
 * @param modifier the modifier of the whole.
 */
@Composable
internal fun CallsEmptyView(
    reason: NoRows,
    onFindSomeoneClick: (() -> Unit)?,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(contentPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.weight(1f))
            Column(
                modifier = Modifier
                    .widthIn(max = 424.dp)
                    .padding(horizontal = 32.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    modifier = Modifier.size(48.dp),
                    imageVector = CompoundIcons.VoiceCall(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconSecondary,
                )
                Spacer(modifier = Modifier.height(16.dp))
                val title = reason.title?.let { stringResource(it) }
                if (title != null) {
                    Text(
                        modifier = Modifier.semantics { heading() },
                        text = title,
                        style = ElementTheme.typography.fontHeadingSmMedium,
                        color = ElementTheme.colors.textPrimary,
                        textAlign = TextAlign.Center,
                    )
                }
                if (reason != NoRows.NoMissedCalls) {
                    if (title != null) Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(SpiralStrings.screen_calls_empty_message),
                        style = ElementTheme.typography.fontBodyMdRegular,
                        color = ElementTheme.colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
                if (reason == NoRows.NoCalls && onFindSomeoneClick != null) {
                    Spacer(modifier = Modifier.height(24.dp))
                    WrappingButton(text = stringResource(SpiralStrings.screen_calls_empty_action), onClick = onFindSomeoneClick)
                }
            }
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

/** «No missed calls» is a title alone (operator, 2026-12-22). */
private val NoRows.title: Int?
    get() = when (this) {
        NoRows.NoCalls -> SpiralStrings.screen_calls_empty_title
        NoRows.NoMissedCalls -> SpiralStrings.screen_calls_empty_missed_title
        NoRows.NotKnown -> null
    }

/** The primary button's look; Element's has one line, and would cut these words at 200 % text. */
@Composable
private fun WrappingButton(text: String, onClick: () -> Unit) {
    Text(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(ElementTheme.colors.bgActionPrimaryRest)
            .clickable(role = Role.Button, onClick = onClick)
            .wrapContentHeight(Alignment.CenterVertically)
            .padding(horizontal = 32.dp, vertical = 12.dp),
        text = text,
        style = ElementTheme.typography.fontBodyLgMedium,
        color = ElementTheme.colors.textOnSolidPrimary,
        textAlign = TextAlign.Center,
    )
}
