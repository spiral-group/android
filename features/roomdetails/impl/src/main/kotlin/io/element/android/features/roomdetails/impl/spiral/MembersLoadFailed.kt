/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.libraries.designsystem.atomic.molecules.IconTitleSubtitleMolecule
import io.element.android.libraries.designsystem.components.BigIcon
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.ui.strings.CommonStrings

/** The members couldn't be read and none is cached: W10 § 1 rule 5's error, with Retry (1.0.3 B14). */
@Composable
fun MembersLoadFailed(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconTitleSubtitleMolecule(
            iconStyle = BigIcon.Style.AlertSolid,
            title = stringResource(CommonStrings.common_something_went_wrong),
            subTitle = stringResource(CommonStrings.common_something_went_wrong_message),
        )
        Spacer(Modifier.height(24.dp))
        OutlinedButton(text = stringResource(CommonStrings.action_retry), size = ButtonSize.Medium, onClick = onRetry)
    }
}

@PreviewsDayNight
@Composable
internal fun MembersLoadFailedPreview() = ElementPreview {
    MembersLoadFailed(onRetry = {})
}
