/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.gallery.spiral

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.atomic.molecules.IconTitleSubtitleMolecule
import io.element.android.libraries.designsystem.components.BigIcon
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * Media and files couldn't load at all (W10 § 6.3, rule 5): the same shape as the empty state, with what went wrong and Retry.
 * A failed read never looks like an empty list.
 */
@Composable
internal fun MediaGalleryErrorContent(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 68.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconTitleSubtitleMolecule(
            modifier = Modifier.fillMaxWidth(),
            title = stringResource(CommonStrings.common_something_went_wrong),
            iconStyle = BigIcon.Style.AlertSolid,
            subTitle = stringResource(CommonStrings.common_something_went_wrong_message),
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            text = stringResource(CommonStrings.action_retry),
            onClick = onRetry,
            size = ButtonSize.Medium,
            modifier = Modifier.testTag(MediaGalleryTestTags.RETRY),
        )
    }
}

/** A later page that didn't come: a small row in the loader's place, the items above it stay (W10 § 6.3). */
@Composable
internal fun LoadMoreRetryRow(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(CommonStrings.error_unknown),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.weight(1f, fill = false),
        )
        TextButton(
            text = stringResource(CommonStrings.action_retry),
            onClick = onRetry,
            size = ButtonSize.Small,
            modifier = Modifier.testTag(MediaGalleryTestTags.RETRY_MORE),
        )
    }
}

@PreviewsDayNight
@Composable
internal fun MediaGalleryErrorContentPreview() = ElementPreview {
    MediaGalleryErrorContent(onRetry = {})
}

@PreviewsDayNight
@Composable
internal fun LoadMoreRetryRowPreview() = ElementPreview {
    LoadMoreRetryRow(onRetry = {})
}
