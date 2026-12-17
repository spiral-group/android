/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.components.preferences.PreferenceCategory
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.feed.api.model.FeedNotificationSettings
import io.element.android.libraries.feed.api.model.FeedPushAudience
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The feed's part of the notification settings (W12 § 6.11): likes, comments and replies, each From everyone or Off; the footer says
 * notices always arrive. Nothing while the feed is off. This is the server's setting: the phone's Feed channel only silences this phone.
 *
 * Whether the section is there is the presenter's first-frame decision from the feed's last answer, so nothing under it moves. While the
 * rows wait, each has the shape it will have: the value's place holds its words unseen, with a spinner over them, at every font size.
 */
@Composable
fun FeedNotificationSettingsView(state: FeedNotificationSettingsState, modifier: Modifier = Modifier) {
    val content = state.content
    if (content == FeedNotificationSettingsContent.Unavailable) return
    PreferenceCategory(
        title = stringResource(SpiralStrings.screen_feed_notification_settings_title),
        modifier = modifier.testTag(TestTags.spiralFeedNotificationSettings),
    ) {
        when (content) {
            FeedNotificationSettingsContent.Loading -> FeedPushKind.entries.forEach { LoadingRow(it) }
            FeedNotificationSettingsContent.Failed -> Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(SpiralStrings.screen_feed_notification_settings_load_failed),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = stringResource(CommonStrings.action_retry),
                    onClick = { state.eventSink(FeedNotificationSettingsEvent.Retry) },
                    size = ButtonSize.Small,
                )
            }
            is FeedNotificationSettingsContent.Loaded -> FeedPushKind.entries.forEach { kind ->
                AudienceRow(kind = kind, audience = content.settings[kind], state = state)
            }
            FeedNotificationSettingsContent.Unavailable -> Unit
        }
        if (state.isSaveFailed) {
            ErrorDialog(
                content = stringResource(SpiralStrings.screen_feed_notification_settings_save_failed),
                onSubmit = { state.eventSink(FeedNotificationSettingsEvent.DismissSaveFailed) },
            )
        }
        Text(
            text = stringResource(SpiralStrings.screen_feed_notification_settings_footer),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun AudienceRow(kind: FeedPushKind, audience: FeedPushAudience, state: FeedNotificationSettingsState) {
    when (audience) {
        // Newer than this build: said, not offered
        is FeedPushAudience.Other -> ListItem(
            supportingContent = { Text(stringResource(SpiralStrings.screen_feed_notification_settings_update_required)) },
        ) {
            Text(stringResource(kind.title))
        }
        FeedPushAudience.Everyone, FeedPushAudience.Off -> if (state.saving == kind) {
            LoadingRow(kind)
        } else {
            AudiencePicker(
                kind = kind,
                audience = audience,
                isEnabled = state.saving == null,
                onSelect = { state.eventSink(FeedNotificationSettingsEvent.Set(kind, it)) },
            )
        }
    }
}

/** The kind, its value at the end, and the two values in a menu on a tap. */
@Composable
private fun AudiencePicker(kind: FeedPushKind, audience: FeedPushAudience, isEnabled: Boolean, onSelect: (FeedPushAudience) -> Unit) {
    var isExpanded by remember { mutableStateOf(false) }
    // At a large font the value goes under the kind, as iOS's settings rows do: neither is broken a letter a line
    val isLarge = LocalDensity.current.fontScale >= LARGE_FONT_SCALE
    val value: @Composable () -> Unit = { ValuePlace(isLarge) { AudienceValue(audience) } }
    Box {
        ListItem(
            supportingContent = value.takeIf { isLarge },
            trailingContent = if (isLarge) null else ListItemContent.Custom { _ -> value() },
            enabled = isEnabled,
            onClick = { isExpanded = true },
        ) {
            Text(stringResource(kind.title))
        }
        DropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }, modifier = Modifier.align(Alignment.TopEnd)) {
            listOf(FeedPushAudience.Everyone, FeedPushAudience.Off).forEach { option ->
                DropdownMenuItem(
                    text = { Text(audienceWords(option)) },
                    onClick = {
                        isExpanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun audienceWords(audience: FeedPushAudience): String = stringResource(
    if (audience == FeedPushAudience.Off) SpiralStrings.screen_feed_notification_settings_off else SpiralStrings.screen_feed_notification_settings_everyone
)

/** A value's words and the menu's chevron. */
@Composable
private fun AudienceValue(audience: FeedPushAudience, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = audienceWords(audience), color = ElementTheme.colors.textSecondary, style = ElementTheme.typography.fontBodyMdRegular)
        Icon(imageVector = CompoundIcons.ChevronDown(), contentDescription = null, tint = ElementTheme.colors.iconSecondary)
    }
}

/**
 * The place of a row's value, the size of the larger of the two values whichever is shown, so that a row has one shape whatever it says
 * or while it waits: the kind wraps the same way beside it. Beside the kind it ends the row; under it, it starts the line.
 */
@Composable
private fun ValuePlace(isLarge: Boolean, content: @Composable () -> Unit) {
    Box(contentAlignment = if (isLarge) Alignment.CenterStart else Alignment.CenterEnd) {
        listOf(FeedPushAudience.Everyone, FeedPushAudience.Off).forEach { AudienceValue(it, Modifier.alpha(0f).clearAndSetSemantics {}) }
        content()
    }
}

/** A row whose value is on its way, in the shape of the row it becomes, with a spinner in the value's place. */
@Composable
private fun LoadingRow(kind: FeedPushKind) {
    val isLarge = LocalDensity.current.fontScale >= LARGE_FONT_SCALE
    val value: @Composable () -> Unit = {
        ValuePlace(isLarge) { CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp) }
    }
    ListItem(
        supportingContent = value.takeIf { isLarge },
        trailingContent = if (isLarge) null else ListItemContent.Custom { _ -> value() },
    ) {
        Text(stringResource(kind.title))
    }
}

/** From here on a row's value goes under its kind. */
private const val LARGE_FONT_SCALE = 1.5f

private val FeedPushKind.title: Int
    get() = when (this) {
        FeedPushKind.Likes -> SpiralStrings.screen_feed_notification_settings_likes
        FeedPushKind.Comments -> SpiralStrings.screen_feed_notification_settings_comments
        FeedPushKind.Replies -> SpiralStrings.screen_feed_notification_settings_replies
    }

/** W12 § 6.11's states, as iOS's previews have them. */
class FeedNotificationSettingsStatePreviewParam : PreviewParameterProvider<FeedNotificationSettingsState> {
    override val values: Sequence<FeedNotificationSettingsState>
        get() = sequenceOf(
            aState(FeedNotificationSettingsContent.Loaded(settings(FeedPushAudience.Everyone, FeedPushAudience.Everyone, FeedPushAudience.Everyone))),
            aState(FeedNotificationSettingsContent.Loaded(settings(FeedPushAudience.Off, FeedPushAudience.Everyone, FeedPushAudience.Off))),
            aState(
                FeedNotificationSettingsContent.Loaded(settings(FeedPushAudience.Off, FeedPushAudience.Everyone, FeedPushAudience.Off)),
                FeedPushKind.Comments
            ),
            aState(FeedNotificationSettingsContent.Loaded(settings(FeedPushAudience.Other("following"), FeedPushAudience.Everyone, FeedPushAudience.Off))),
            aState(FeedNotificationSettingsContent.Loading),
            aState(FeedNotificationSettingsContent.Failed),
        )

    private fun settings(likes: FeedPushAudience, comments: FeedPushAudience, replies: FeedPushAudience) =
        FeedNotificationSettings(likes = likes, comments = comments, replies = replies)

    private fun aState(content: FeedNotificationSettingsContent, saving: FeedPushKind? = null) =
        FeedNotificationSettingsState(content = content, saving = saving, isSaveFailed = false, eventSink = {})
}

@PreviewsDayNight
@Composable
internal fun FeedNotificationSettingsViewPreview(@PreviewParameter(FeedNotificationSettingsStatePreviewParam::class) state: FeedNotificationSettingsState) =
    ElementPreview {
        FeedNotificationSettingsView(state = state)
    }
