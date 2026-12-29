/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralcall.impl.language.languageName
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings

/** The language a person is heard in, on their avatar or picture (iOS `NativeCallTranslationBadge`); left to right in every language. */
@Composable
internal fun HeardInBadge(language: LanguageLabel, modifier: Modifier = Modifier, isCompact: Boolean = false) =
    TranslationBadge(language, description = heardInText(language), modifier = modifier, isCompact = isCompact)

/**
 * A translation on a face: [language], and what it is to a screen reader. [isPending]: asked for and not made yet, so ringed, not filled, as
 * a job is; its size is the same.
 */
@Composable
internal fun TranslationBadge(
    language: LanguageLabel,
    description: String,
    modifier: Modifier = Modifier,
    isCompact: Boolean = false,
    isPending: Boolean = false,
) {
    val colors = callColors()
    val ink = if (isPending) colors.controlIcon else colors.onSolid
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier = modifier
                .clearAndSetSemantics { contentDescription = description }
                .background(if (isPending) colors.control else ElementTheme.colors.bgAccentRest, CircleShape)
                .border(if (isCompact) 1.dp else 2.dp, if (isPending) ElementTheme.colors.bgAccentRest else colors.control, CircleShape)
                .padding(horizontal = if (isCompact) 6.dp else 10.dp, vertical = if (isCompact) 2.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isCompact) 2.dp else 4.dp),
        ) {
            Icon(
                imageVector = CompoundIcons.Translate(),
                contentDescription = null,
                tint = ink,
                modifier = Modifier.size(if (isCompact) 12.dp else 16.dp),
            )
            Text(
                text = language.chip,
                style = if (isCompact) ElementTheme.typography.fontBodyXsMedium else ElementTheme.typography.fontBodySmMedium,
                color = ink,
                maxLines = 1,
            )
        }
    }
}

/** «You hear them in Ukrainian»: the badge's words, for a node that says the whole person. */
@Composable
internal fun heardInText(language: LanguageLabel): String {
    val name = languageName(language.code, LocalConfiguration.current.locales[0], language.catalogName)
    return stringResource(SpiralStrings.a11y_native_call_participant_heard_in, name)
}
