/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.about

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.components.preferences.PreferenceCategory
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.SpiralPreferencePage
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * About (W10 § 8.7, as iOS's `LegalInformationScreen`): Spiral's legal pages and the open-source licences, then where the app's and the
 * server's source are, and the footer. A row that leaves the app carries the pop-out glyph; the mail row shows its address.
 */
@Composable
fun SpiralAboutView(
    onLegalClick: (LegalTarget) -> Unit,
    onOpenSourceLicensesClick: () -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SpiralPreferencePage(
        modifier = modifier,
        onBackClick = onBackClick,
        title = stringResource(CommonStrings.common_about),
    ) {
        PreferenceCategory(showTopDivider = false) {
            SpiralLegals.legal.forEach { LegalRow(it, onLegalClick) }
            ListItem(
                content = { Text(stringResource(CommonStrings.common_open_source_licenses)) },
                onClick = onOpenSourceLicensesClick,
            )
        }
        PreferenceCategory {
            SpiralLegals.sources.forEach { LegalRow(it, onLegalClick) }
        }
        Text(
            text = stringResource(SpiralStrings.screen_legal_information_based_on_element_spiral),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun LegalRow(legal: SpiralLegal, onClick: (LegalTarget) -> Unit) {
    val target = legal.target
    ListItem(
        content = { Text(stringResource(legal.title)) },
        // The address under the title, whole at any text size
        supportingContent = (target as? LegalTarget.Mail)?.let { mail -> { Text(mail.address) } },
        trailingContent = (target as? LegalTarget.Page)?.let {
            ListItemContent.Icon(
                iconSource = IconSource.Vector(CompoundIcons.PopOut()),
                tintColor = ElementTheme.colors.iconTertiary,
            )
        },
        onClick = { onClick(legal.target) },
    )
}

@PreviewsDayNight
@Composable
internal fun SpiralAboutViewPreview() = ElementPreview {
    SpiralAboutView(onLegalClick = {}, onOpenSourceLicensesClick = {}, onBackClick = {})
}
