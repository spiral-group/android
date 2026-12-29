/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabPage
import io.element.android.features.hometabs.api.HomeTabReselectionEffect
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.features.hometabs.api.SettingsTarget
import io.element.android.features.preferences.impl.R
import io.element.android.features.preferences.impl.root.PreferencesRootEvent
import io.element.android.features.preferences.impl.root.PreferencesRootState
import io.element.android.features.preferences.impl.root.PreferencesRootStatePreviewParam
import io.element.android.features.preferences.impl.root.aPreferencesRootState
import io.element.android.features.preferences.impl.userstatus.UserStatusView
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.designsystem.components.async.AsyncActionIndicator
import io.element.android.libraries.designsystem.components.async.AsyncIndicator
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.spiralReadableWidth
import io.element.android.libraries.designsystem.text.forMatrixId
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListItemStyle
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.emoji.api.picker.EmojiPickerRenderer
import io.element.android.libraries.emoji.api.picker.NoOpEmojiPickerRenderer
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.ui.components.DisplayNameWithStatus
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * The root of the settings (W10 § 8.1), with the rows that have a page today; the theme and the media stand where Appearance & media
 * will. Your data and Delete account need the account's platform ([hasPlatform]), Phone number a number, or a way to add one
 * ([showsPhoneNumber]).
 */
@Composable
fun SpiralSettingsRootView(
    state: PreferencesRootState,
    scope: HomeTabScope,
    onOpen: (SettingsTarget) -> Unit,
    onReportProblem: () -> Unit,
    modifier: Modifier = Modifier,
    deviceId: String? = null,
    onShareProfile: (() -> Unit)? = null,
    hasPlatform: Boolean = true,
    showsPhoneNumber: Boolean = false,
    emojiPickerRenderer: EmojiPickerRenderer = NoOpEmojiPickerRenderer,
) {
    val scrollState = rememberScrollState()
    HomeTabReselectionEffect(scope) { scrollState.animateScrollTo(0) }
    Box(modifier = modifier) {
        HomeTabPage(
            title = stringResource(CommonStrings.common_settings),
            scope = scope,
            hasReadableWidth = true,
            actions = {
                // The person's own link; none for an ID no link can carry
                if (onShareProfile != null) {
                    IconButton(onClick = onShareProfile, modifier = Modifier.testTag(TestTags.spiralSettingsShareProfile)) {
                        Icon(CompoundIcons.ShareAndroid(), stringResource(SpiralStrings.a11y_settings_share_profile))
                    }
                }
            },
        ) { contentPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(contentPadding)
                    .spiralReadableWidth(),
            ) {
                ProfileRow(
                    user = state.myUser,
                    onClick = { onOpen(SettingsTarget.EditProfile) },
                )
                UserStatusRows(state, emojiPickerRenderer)
                SectionDivider()
                SettingsRow(
                    text = stringResource(SpiralStrings.screen_invite_people_title),
                    icon = CompoundIcons.UserAdd(),
                    modifier = Modifier.testTag(TestTags.spiralSettingsInvite),
                    onClick = { onOpen(SettingsTarget.InviteToSpiral) },
                )
                SectionDivider()
                SecurityAndPrivacyRows(state, hasPlatform, showsPhoneNumber, onOpen)
                SectionDivider()
                AppRows(state, onOpen, onReportProblem)
                SectionDivider()
                SettingsRow(
                    text = stringResource(SpiralStrings.screen_signout_preference_item_spiral),
                    icon = CompoundIcons.SignOut(),
                    style = ListItemStyle.Destructive,
                    modifier = Modifier.testTag(TestTags.spiralSettingsSignOut),
                    onClick = { onOpen(SettingsTarget.SignOut) },
                )
                if (hasPlatform) {
                    SectionDivider()
                    SettingsRow(
                        text = stringResource(CommonStrings.action_delete_account),
                        icon = CompoundIcons.Delete(),
                        style = ListItemStyle.Destructive,
                        modifier = Modifier.testTag(TestTags.spiralSettingsDeleteAccount),
                        onClick = { onOpen(SettingsTarget.DeleteAccount) },
                    )
                }
                SectionDivider()
                Version(
                    version = state.version,
                    deviceId = deviceId,
                    onClick = { state.eventSink(PreferencesRootEvent.OnVersionInfoClick) }.takeUnless { state.showDeveloperSettings },
                )
            }
        }
        state.userStatusState?.let { UserStatusUpdateIndicator(it.updateStatusAction) }
    }
}

/**
 * The person's status under the profile, as iOS 1.0.4 (DECISIONS 2026-11-30), in its own group: «What's your status?», or the status
 * with Clear. While the homeserver is asked whether it has user status, an unseen row of the same size holds the place; a server without
 * it, or a check that failed, shows nothing.
 */
@Composable
private fun ColumnScope.UserStatusRows(
    state: PreferencesRootState,
    emojiPickerRenderer: EmojiPickerRenderer,
) {
    val userStatusState = state.userStatusState
    when {
        userStatusState != null -> {
            SectionDivider()
            UserStatusView(
                state = userStatusState,
                emojiPickerRenderer = emojiPickerRenderer,
                modifier = Modifier.fillMaxWidth().testTag(TestTags.spiralSettingsUserStatus),
            )
        }
        state.isUserStatusChecking -> {
            SectionDivider()
            ListItem(
                // Unseen and unsaid; its tag tells a test that the place is held
                modifier = Modifier.alpha(0f).clearAndSetSemantics { testTag = TestTags.spiralSettingsUserStatusPlaceholder.value },
                content = { Text(stringResource(R.string.screen_settings_user_status_placeholder)) },
                leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Reaction())),
            )
        }
    }
}

/** «Saving…» while a status is written, «Failed» when it wasn't (Element's indicator, as its settings). */
@Composable
private fun BoxScope.UserStatusUpdateIndicator(updateStatusAction: AsyncAction<Unit>) {
    AsyncActionIndicator(
        asyncAction = updateStatusAction,
        modifier = Modifier
            .align(Alignment.TopCenter)
            .statusBarsPadding(),
        loading = { AsyncIndicator.Loading(text = stringResource(CommonStrings.common_saving)) },
        failure = { _ -> AsyncIndicator.Failure(text = stringResource(CommonStrings.common_failed)) },
    )
}

@Composable
private fun ColumnScope.SecurityAndPrivacyRows(
    state: PreferencesRootState,
    hasPlatform: Boolean,
    showsPhoneNumber: Boolean,
    onOpen: (SettingsTarget) -> Unit,
) {
    SettingsRow(
        text = stringResource(CommonStrings.common_security),
        icon = CompoundIcons.Lock(),
        // Encryption is inside: the dot says recovery needs setting up
        hasBadge = state.preferencesAccountState.showSecureBackup && state.preferencesAccountState.showSecureBackupBadge,
        modifier = Modifier.testTag(TestTags.spiralSettingsSecurity),
        onClick = { onOpen(SettingsTarget.Security) },
    )
    if (showsPhoneNumber) {
        SettingsRow(
            text = stringResource(SpiralStrings.screen_phone_number_title),
            icon = CompoundIcons.Mobile(),
            modifier = Modifier.testTag(TestTags.spiralSettingsPhoneNumber),
            onClick = { onOpen(SettingsTarget.PhoneNumber) },
        )
    }
    SettingsRow(
        text = stringResource(SpiralStrings.screen_settings_privacy_title),
        icon = CompoundIcons.Admin(),
        onClick = { onOpen(SettingsTarget.Privacy) },
    )
    SettingsRow(
        text = stringResource(R.string.screen_notification_settings_title),
        icon = CompoundIcons.Notifications(),
        onClick = { onOpen(SettingsTarget.Notifications) },
    )
    if (hasPlatform) {
        SettingsRow(
            text = stringResource(SpiralStrings.screen_your_data_title),
            icon = CompoundIcons.Download(),
            modifier = Modifier.testTag(TestTags.spiralSettingsYourData),
            onClick = { onOpen(SettingsTarget.YourData) },
        )
    }
}

@Composable
private fun ColumnScope.AppRows(
    state: PreferencesRootState,
    onOpen: (SettingsTarget) -> Unit,
    onReportProblem: () -> Unit,
) {
    // One page for the theme and the media (W10 § 8.6); the row says the theme
    ListItem(
        modifier = Modifier.testTag(TestTags.spiralSettingsAppearance),
        content = { Text(stringResource(SpiralStrings.screen_settings_appearance_media_title)) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.DarkMode())),
        trailingContent = ListItemContent.Text(state.theme.getText()),
        onClick = { onOpen(SettingsTarget.AppearanceAndMedia) },
    )
    SettingsRow(
        text = stringResource(CommonStrings.common_about),
        icon = CompoundIcons.Info(),
        onClick = { onOpen(SettingsTarget.About) },
    )
    // The app's logs to support by email (1.0.5, operator 2026-12-18), after About as on iOS
    SettingsRow(
        text = stringResource(CommonStrings.common_report_a_problem),
        icon = CompoundIcons.ChatProblem(),
        modifier = Modifier.testTag(TestTags.spiralSettingsReportProblem),
        onClick = onReportProblem,
    )
    if (state.showDeveloperSettings) {
        SettingsRow(
            text = stringResource(CommonStrings.common_developer_options),
            icon = CompoundIcons.Code(),
            onClick = { onOpen(SettingsTarget.DeveloperSettings) },
        )
    }
}

@Composable
private fun ProfileRow(
    user: MatrixUser,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(TestTags.settingsUserProfile)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(
            avatarData = user.getAvatarData(AvatarSize.UserPreference),
            avatarType = AvatarType.User,
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column {
            // As iOS's userSection: the name line stays, empty without a name, so the row neither jumps when the name comes nor says
            // the ID twice. An empty line is no node for TalkBack; a space keeps the line's height, which an empty text doesn't
            val name = user.displayName.orEmpty()
            // The status emoji after the name, as iOS's hero (1.0.4); the name gives way first
            DisplayNameWithStatus(
                name = name.ifEmpty { " " },
                status = user.displayedStatus,
                modifier = if (name.isEmpty()) Modifier.clearAndSetSemantics {} else Modifier,
                style = ElementTheme.typography.fontHeadingMdRegular,
                nameColor = ElementTheme.colors.textPrimary,
            )
            Text(
                // Under a name, the handle: the whole ID is on the profile's page. Without one, the whole ID, as iOS's userSection
                text = if (name.isEmpty()) user.userId.value else user.userId.value.substringBefore(':'),
                style = ElementTheme.typography.fontBodyMdRegular.forMatrixId(),
                color = ElementTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SettingsRow(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: ListItemStyle = ListItemStyle.Default,
    hasBadge: Boolean = false,
) {
    ListItem(
        modifier = modifier,
        content = { Text(text) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(icon)),
        trailingContent = ListItemContent.Badge.takeIf { hasBadge },
        style = style,
        onClick = onClick,
    )
}

@Composable
private fun SectionDivider() {
    HorizontalDivider(
        thickness = 8.dp,
        color = ElementTheme.colors.bgSubtleSecondary,
    )
}

/** The version and this device's ID, both selectable, for a report (iOS `SettingsScreen.versionSection`). */
@Composable
private fun ColumnScope.Version(
    version: String,
    deviceId: String?,
    onClick: (() -> Unit)?,
) {
    SelectionContainer(
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .clickable(enabled = onClick != null, onClick = onClick ?: {})
            .padding(16.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = version,
                textAlign = TextAlign.Center,
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
            )
            if (deviceId != null) {
                Text(
                    modifier = Modifier.testTag(TestTags.spiralSettingsDeviceId),
                    text = deviceId,
                    textAlign = TextAlign.Center,
                    style = ElementTheme.typography.fontBodySmRegular.copy(textDirection = TextDirection.Ltr),
                    color = ElementTheme.colors.textSecondary,
                )
            }
        }
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralSettingsRootViewPreview(@PreviewParameter(PreferencesRootStatePreviewParam::class) state: PreferencesRootState) = ElementPreview {
    ContentToPreview(state)
}

@Preview(widthDp = 320, heightDp = 1100, fontScale = 2f)
@Composable
internal fun SpiralSettingsRootViewLargeFontPreview() = ElementPreview {
    ContentToPreview(aPreferencesRootState())
}

@Preview(widthDp = 900, heightDp = 800)
@Composable
internal fun SpiralSettingsRootViewWidePreview() = ElementPreview {
    ContentToPreview(aPreferencesRootState())
}

/** An account with a phone number: the one row more. */
@PreviewsDayNight
@Composable
internal fun SettingsWithPhoneNumberPreview() = ElementPreview {
    ContentToPreview(aPreferencesRootState(), showsPhoneNumber = true)
}

@Composable
private fun ContentToPreview(state: PreferencesRootState, showsPhoneNumber: Boolean = false) {
    SpiralSettingsRootView(
        state = state,
        scope = object : HomeTabScope {
            override val bottomBarPadding: PaddingValues = PaddingValues(bottom = 96.dp)
            override val reselections: Flow<Unit> = emptyFlow()
            override fun open(route: HomeRoute) = Unit
        },
        onOpen = {},
        onReportProblem = {},
        showsPhoneNumber = showsPhoneNumber,
        deviceId = "ABCDEFGHIJ",
    )
}
