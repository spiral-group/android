/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.userprofile.shared

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.userprofile.api.UserProfileVerificationState
import io.element.android.libraries.designsystem.atomic.atoms.MatrixBadgeAtom
import io.element.android.libraries.designsystem.atomic.atoms.PlaceholderAtom
import io.element.android.libraries.designsystem.atomic.molecules.MatrixBadgeRowMolecule
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.modifiers.niceClickable
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.preview.USER_NAME_ALICE
import io.element.android.libraries.designsystem.spiral.avatarRipple // AGENT-PLATFORM
import io.element.android.libraries.designsystem.text.forMatrixId
import io.element.android.libraries.designsystem.text.isolatedLtr
import io.element.android.libraries.designsystem.text.readWithoutIsolates
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.DisplayedStatus
import io.element.android.libraries.matrix.ui.model.toText
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.toImmutableList

@Composable
fun UserProfileHeaderSection(
    avatarUrl: String?,
    userId: UserId,
    userName: String?,
    verificationState: UserProfileVerificationState,
    openAvatarPreview: (url: String) -> Unit,
    onUserIdClick: () -> Unit,
    withdrawVerificationClick: () -> Unit,
    displayedStatus: DisplayedStatus?,
    modifier: Modifier = Modifier,
    isNameLoading: Boolean = false, // AGENT-PLATFORM: the name's line holds a placeholder while it is read
    roleLine: String? = null, // AGENT-PLATFORM: an agent's role, between its name and its status
    presenceLine: String? = null, // AGENT-PLATFORM: «online», «last seen …», under the name or the role (W10 § 7.5); blank holds its place
    isOnline: Boolean = false, // AGENT-PLATFORM: «online» reads in the primary colour, as iOS's
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Avatar(
            avatarData = AvatarData(userId.value, userName, avatarUrl, AvatarSize.UserHeader),
            avatarType = AvatarType.User,
            contentDescription = stringResource(CommonStrings.a11y_user_avatar),
            modifier = Modifier
                .clickable( // AGENT-PLATFORM: not clipped, an agent's badge crosses the circle
                    interactionSource = null,
                    indication = avatarRipple(AvatarSize.UserHeader),
                    enabled = avatarUrl != null,
                    onClickLabel = stringResource(CommonStrings.action_view),
                ) {
                    avatarUrl?.let(openAvatarPreview)
                }
                .testTag(TestTags.memberDetailAvatar)
        )
        Spacer(modifier = Modifier.height(24.dp))
        if (userName != null) {
            Text(
                modifier = Modifier
                    .clipToBounds()
                    .semantics {
                        heading()
                    },
                text = userName,
                style = ElementTheme.typography.fontHeadingLgBold,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(12.dp))
        } else if (isNameLoading) { // AGENT-PLATFORM: as tall as the name, so nothing moves when it comes
            Box(contentAlignment = Alignment.Center) {
                Text(text = " ", style = ElementTheme.typography.fontHeadingLgBold, modifier = Modifier.clearAndSetSemantics {})
                PlaceholderAtom(width = 160.dp, height = 24.dp)
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
        roleLine?.let {
            // AGENT-PLATFORM
            Text(text = it, style = ElementTheme.typography.fontBodyLgMedium, color = ElementTheme.colors.textSecondary, textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(12.dp))
        }
        presenceLine?.let {
            // AGENT-PLATFORM: the blank line holding the presence's place says nothing
            Text(
                text = it,
                modifier = if (it.isBlank()) Modifier.clearAndSetSemantics {} else Modifier,
                style = ElementTheme.typography.fontBodyLgRegular,
                color = if (isOnline) ElementTheme.colors.textPrimary else ElementTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
        displayedStatus?.let { status ->
            Text(
                text = status.toText(),
                style = ElementTheme.typography.fontBodyLgMedium,
                color = ElementTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
        val userIdDescription = stringResource(CommonStrings.common_username) + ", " + userId.value // AGENT-PLATFORM: the ID line says what it is
        val copyLabel = stringResource(CommonStrings.action_copy) // AGENT-PLATFORM
        Text(
            modifier = Modifier
                .niceClickable { onUserIdClick() }
                // AGENT-PLATFORM: a screen reader hears «Username, @x:y» and that a tap copies it, not a bare Matrix ID (A9 § 3.6, A4)
                .semantics {
                    contentDescription = userIdDescription
                    // AGENT-PLATFORM: without a name the ID stands in its place, so it is the screen's heading (A9 § 3.6, A6)
                    if (userName == null) heading()
                    onClick(label = copyLabel) {
                        onUserIdClick()
                        true
                    }
                },
            text = userId.value,
            style = ElementTheme.typography.fontBodyLgRegular.forMatrixId(), // AGENT-PLATFORM: an ID reads left to right on an RTL screen
            color = ElementTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(12.dp))
        when (verificationState) {
            UserProfileVerificationState.UNKNOWN, UserProfileVerificationState.UNVERIFIED -> Unit
            UserProfileVerificationState.VERIFIED -> {
                MatrixBadgeRowMolecule(
                    data = listOf(
                        MatrixBadgeAtom.MatrixBadgeData(
                            text = stringResource(CommonStrings.common_verified),
                            icon = CompoundIcons.Verified(),
                            type = MatrixBadgeAtom.Type.Positive,
                        )
                    ).toImmutableList(),
                )
            }
            UserProfileVerificationState.VERIFICATION_VIOLATION -> {
                Spacer(modifier = Modifier.height(16.dp))

                // AGENT-PLATFORM: an ID inside the sentence reads left to right on an RTL screen, and is read without the isolates
                val pinViolation = stringResource(CommonStrings.crypto_identity_change_profile_pin_violation, userName ?: userId.value.isolatedLtr())
                Text(
                    modifier = Modifier.readWithoutIsolates(pinViolation),
                    text = pinViolation,
                    color = ElementTheme.colors.textCriticalPrimary,
                    style = ElementTheme.typography.fontBodyMdMedium,
                )

                Spacer(modifier = Modifier.height(16.dp))

                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    size = ButtonSize.MediumLowPadding,
                    text = stringResource(CommonStrings.crypto_identity_change_withdraw_verification_action),
                    onClick = withdrawVerificationClick,
                )
            }
        }
        Spacer(Modifier.height(40.dp))
    }
}

@PreviewsDayNight
@Composable
internal fun UserProfileHeaderSectionPreview() = ElementPreview {
    UserProfileHeaderSection(
        avatarUrl = null,
        userId = UserId("@alice:example.com"),
        userName = USER_NAME_ALICE,
        verificationState = UserProfileVerificationState.VERIFIED,
        displayedStatus = DisplayedStatus.InCall(0L),
        openAvatarPreview = {},
        onUserIdClick = {},
        withdrawVerificationClick = {},
    )
}

@PreviewsDayNight
@Composable
internal fun UserProfileHeaderSectionWithVerificationViolationPreview() = ElementPreview {
    UserProfileHeaderSection(
        avatarUrl = null,
        userId = UserId("@alice:example.com"),
        userName = USER_NAME_ALICE,
        verificationState = UserProfileVerificationState.VERIFICATION_VIOLATION,
        displayedStatus = DisplayedStatus.InCall(0L),
        openAvatarPreview = {},
        onUserIdClick = {},
        withdrawVerificationClick = {},
    )
}
