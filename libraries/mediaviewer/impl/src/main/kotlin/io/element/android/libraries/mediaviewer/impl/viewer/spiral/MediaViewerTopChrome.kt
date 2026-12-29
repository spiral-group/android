/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.mediaviewer.impl.util.bgCanvasWithTransparency
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerPageData
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The top of the viewer (W10 § 6.1): close, who sent the media with "Today, 14:32 · 2 of 14" under it, and ⋯. A loading page
 * reads "Loading more…"; an avatar names its person or room for a screen reader only. With nothing in ⋯ its place stays
 * empty, so the title never moves.
 */
@Composable
internal fun MediaViewerTopChrome(
    page: MediaViewerPageData?,
    avatarHeading: AvatarHeading?,
    position: MediaViewerPosition?,
    controls: MediaViewerControls,
    onClose: () -> Unit,
    onMoreAction: (MoreAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    TopAppBar(
        modifier = modifier,
        title = {
            // An avatar always has its heading, whatever its page shows; never the media's title, which names a sender
            if (avatarHeading != null) InvisibleAvatarHeading(avatarHeading) else MediaViewerTitle(page = page, position = position)
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = bgCanvasWithTransparency),
        navigationIcon = {
            IconButton(onClick = onClose, modifier = Modifier.testTag(MediaViewerTestTags.CLOSE)) {
                Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_close))
            }
        },
        actions = { MediaViewerMoreMenu(controls = controls, onAction = onMoreAction) },
    )
}

/**
 * An avatar has no title text (W10 § 6.1): the person's or room's name ([AvatarHeading]) is the screen's heading for a screen reader only, an
 * empty box across the title's place that draws nothing (the operator, 2026-11-29: «Невидимий заголовок»).
 */
@Composable
private fun InvisibleAvatarHeading(heading: AvatarHeading) {
    val label = when (heading) {
        is AvatarHeading.Named -> heading.name
        AvatarHeading.Unnamed -> stringResource(CommonStrings.a11y_avatar)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) {
                heading()
                contentDescription = label
            }
            .testTag(MediaViewerTestTags.TITLE),
    )
}

@Composable
private fun MediaViewerTitle(
    page: MediaViewerPageData?,
    position: MediaViewerPosition?,
) {
    Column(modifier = Modifier.semantics(mergeDescendants = true) { heading() }.testTag(MediaViewerTestTags.TITLE)) {
        when (page) {
            is MediaViewerPageData.MediaViewerData -> {
                val info = page.mediaInfo
                Text(
                    text = info.senderName ?: info.senderId?.value.orEmpty(),
                    style = ElementTheme.typography.fontBodyMdMedium,
                    color = ElementTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val day = rememberViewerDay(info)
                val subtitle = listOfNotNull(
                    day,
                    position?.let { stringResource(SpiralStrings.screen_media_viewer_position, it.number, it.count) },
                ).joinToString(stringResource(SpiralStrings.common_call_length_separator))
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        // Tabular digits, so that "2 of 14" doesn't shift as the numbers change.
                        style = ElementTheme.typography.fontBodySmRegular.merge(TextStyle(fontFeatureSettings = "tnum")),
                        color = ElementTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            is MediaViewerPageData.Loading -> Text(
                text = stringResource(CommonStrings.common_loading_more),
                style = ElementTheme.typography.fontBodyMdMedium,
                color = ElementTheme.colors.textPrimary,
            )
            is MediaViewerPageData.Failure, null -> Unit
        }
    }
}

@Composable
private fun MediaViewerMoreMenu(
    controls: MediaViewerControls,
    onAction: (MoreAction) -> Unit,
) {
    if (controls.more.isEmpty()) {
        Box(modifier = Modifier.size(48.dp))
        return
    }
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.testTag(MediaViewerTestTags.MORE)) {
            Icon(imageVector = CompoundIcons.OverflowVertical(), contentDescription = stringResource(SpiralStrings.a11y_media_viewer_more))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            controls.more.forEach { action ->
                val enabled = action != MoreAction.Save || controls.canSave
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(action.label()),
                            color = if (action == MoreAction.Delete) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textPrimary,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = action.icon(),
                            contentDescription = null,
                            tint = if (action == MoreAction.Delete) ElementTheme.colors.iconCriticalPrimary else ElementTheme.colors.iconPrimary,
                        )
                    },
                    enabled = enabled,
                    onClick = {
                        expanded = false
                        onAction(action)
                    },
                )
            }
        }
    }
}

private fun MoreAction.label() = when (this) {
    MoreAction.ViewInChat -> CommonStrings.action_view_in_timeline
    MoreAction.Save -> CommonStrings.action_download
    MoreAction.Delete -> CommonStrings.action_delete_file
}

@Composable
private fun MoreAction.icon() = when (this) {
    MoreAction.ViewInChat -> CompoundIcons.VisibilityOn()
    MoreAction.Save -> CompoundIcons.Download()
    MoreAction.Delete -> CompoundIcons.Delete()
}
