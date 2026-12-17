/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.privacy

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import io.element.android.features.preferences.impl.R
import io.element.android.features.preferences.impl.moderation.BlockedUsersSection
import io.element.android.features.preferences.impl.moderation.InvitesSection
import io.element.android.features.preferences.impl.moderation.MediaSection
import io.element.android.features.preferences.impl.moderation.ModerationAndSafetyEvent
import io.element.android.features.preferences.impl.moderation.ModerationAndSafetyState
import io.element.android.features.preferences.impl.moderation.aModerationAndSafetyState
import io.element.android.libraries.designsystem.atomic.atoms.PlaceholderAtom
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.components.preferences.PreferenceCategory
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.SpiralPreferencePage
import io.element.android.libraries.designsystem.spiral.spiralReadableWidth
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.utils.snackbar.LocalSnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/**
 * Privacy (W10 § 8.3): Third-party AI first, then upstream's presence (with the account's description: it is also the server's
 * privacy, mutual), invites, media in the timeline and blocked users. Replaces `ModerationAndSafetyView` at its node.
 */
@Composable
fun SpiralPrivacyView(
    state: ModerationAndSafetyState,
    aiConsent: AiConsentRowState,
    onBackClick: () -> Unit,
    onOpenBlockedUsers: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarMessage by LocalSnackbarDispatcher.current.collectSnackbarMessageAsState()
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = snackbarMessage)
    SpiralPreferencePage(
        modifier = modifier,
        onBackClick = onBackClick,
        title = stringResource(SpiralStrings.screen_settings_privacy_title),
        snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.navigationBarsPadding()) },
    ) {
        Column(modifier = Modifier.spiralReadableWidth()) {
            if (aiConsent.row != AiConsentRow.NoPlatform) {
                PreferenceCategory(showTopDivider = false) {
                    AiConsentItem(aiConsent)
                }
            }
            PresenceSection(state)
            InvitesSection(state)
            MediaSection(state)
            if (state.showBlockedUsersItem) {
                BlockedUsersSection(
                    numberOfBlockedUsers = state.numberOfBlockedUsers,
                    onOpenBlockedUsers = onOpenBlockedUsers,
                )
            }
        }
    }
}

@Composable
private fun AiConsentItem(state: AiConsentRowState) {
    val row = state.row
    ListItem(
        modifier = Modifier.testTag(TestTags.spiralPrivacyAiConsent),
        content = { Text(stringResource(SpiralStrings.screen_advanced_settings_ai_consent_title)) },
        supportingContent = {
            Text(
                stringResource(
                    if (row == AiConsentRow.Failed) {
                        CommonStrings.common_something_went_wrong_message
                    } else {
                        SpiralStrings.screen_advanced_settings_ai_consent_description
                    }
                )
            )
        },
        trailingContent = when (row) {
            is AiConsentRow.Known -> ListItemContent.Switch(checked = row.granted)
            // Drawn as it was, without taking taps until this opening's read answers (W10 § 1 rule 4)
            is AiConsentRow.Remembered -> ListItemContent.Switch(checked = row.granted)
            is AiConsentRow.Saving -> ListItemContent.Custom { SwitchSized { CircularProgressIndicator(modifier = Modifier.size(24.dp)) } }
            AiConsentRow.Reading -> ListItemContent.Custom { SwitchPlaceholder() }
            AiConsentRow.Failed -> ListItemContent.Custom {
                TextButton(text = stringResource(CommonStrings.action_retry), onClick = { state.eventSink(AiConsentRowEvent.Retry) })
            }
            AiConsentRow.NoPlatform -> null
        },
        enabled = row !is AiConsentRow.Saving,
        onClick = when (row) {
            is AiConsentRow.Known -> fun() = state.eventSink(AiConsentRowEvent.Set(!row.granted))
            AiConsentRow.Failed -> fun() = state.eventSink(AiConsentRowEvent.Retry)
            else -> null
        },
    )
}

@Composable
private fun SwitchSized(content: @Composable () -> Unit) {
    Box(modifier = Modifier.size(width = 52.dp, height = 32.dp), contentAlignment = Alignment.Center) { content() }
}

/** The switch's shape, after a short wait (W10 § 1 rule 3); one element for TalkBack. */
@Composable
private fun SwitchPlaceholder() {
    var isShown by remember { mutableStateOf(false) }
    val isPreview = LocalInspectionMode.current
    LaunchedEffect(Unit) {
        delay(250.milliseconds)
        isShown = true
    }
    val loading = stringResource(CommonStrings.common_loading)
    SwitchSized {
        if (isShown || isPreview) {
            PlaceholderAtom(
                width = 52.dp,
                height = 32.dp,
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp)) // raw: a Material switch track's full round
                    .clearAndSetSemantics { contentDescription = loading },
            )
        }
    }
}

@Composable
private fun PresenceSection(state: ModerationAndSafetyState) {
    PreferenceCategory(title = stringResource(R.string.screen_moderation_and_safety_share_presence_heading)) {
        ListItem(
            content = { Text(stringResource(R.string.screen_advanced_settings_share_presence)) },
            supportingContent = { Text(stringResource(SpiralStrings.screen_advanced_settings_share_presence_account_description)) },
            trailingContent = ListItemContent.Switch(checked = state.isSharePresenceEnabled),
            onClick = { state.eventSink(ModerationAndSafetyEvent.SetSharePresenceEnabled(!state.isSharePresenceEnabled)) },
        )
    }
}

internal class AiConsentRowPreviewParam : PreviewParameterProvider<AiConsentRow> {
    override val values = sequenceOf(
        AiConsentRow.Known(granted = true),
        AiConsentRow.Known(granted = false),
        AiConsentRow.Reading,
        AiConsentRow.Remembered(granted = true),
        AiConsentRow.Saving(granted = true),
        AiConsentRow.Failed,
        AiConsentRow.NoPlatform,
    )
}

@PreviewsDayNight
@Composable
internal fun SpiralPrivacyViewPreview(@PreviewParameter(AiConsentRowPreviewParam::class) row: AiConsentRow) = ElementPreview {
    SpiralPrivacyView(
        state = aModerationAndSafetyState(numberOfBlockedUsers = 2),
        aiConsent = AiConsentRowState(row = row, eventSink = {}),
        onBackClick = {},
        onOpenBlockedUsers = {},
    )
}
