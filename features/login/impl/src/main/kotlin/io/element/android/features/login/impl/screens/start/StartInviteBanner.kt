/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.spiral.SpiralStartColors
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spirallinks.InviteLookup

/** Who invites, and that they will know. */
@Composable
internal fun StartInviteBanner(
    invite: StartInvite,
    colors: SpiralStartColors,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .startCard(colors)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.clearAndSetSemantics {}) {
            when (invite) {
                is StartInvite.Person -> Avatar(
                    avatarData = AvatarData(id = invite.id, name = invite.name, size = AvatarSize.UserListItem),
                    avatarType = AvatarType.User,
                    forcedAvatarSize = avatarSize,
                )
                StartInvite.Campaign -> CardIcon(CompoundIcons.UserAdd(), colors)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = when (invite) {
                    is StartInvite.Person -> stringResource(SpiralStrings.screen_start_invited_by, invite.name)
                    StartInvite.Campaign -> stringResource(SpiralStrings.screen_start_invited)
                },
                style = ElementTheme.typography.fontBodyMdMedium,
                color = colors.text,
            )
            Text(
                text = when (invite) {
                    is StartInvite.Person -> stringResource(SpiralStrings.screen_start_invited_by_hint, invite.name)
                    StartInvite.Campaign -> stringResource(SpiralStrings.screen_start_invited_hint)
                },
                style = ElementTheme.typography.fontBodySmRegular,
                color = colors.secondaryText,
            )
        }
    }
}

/** That the invitation can't be used, and what to do, in the sign-in page's own words. Said aloud, as it comes by itself. */
@Composable
internal fun DeadInviteNote(
    why: InviteLookup.Dead,
    colors: SpiralStartColors,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .startCard(colors)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CardIcon(CompoundIcons.Info(), colors)
        Text(
            text = stringResource(
                when (why) {
                    InviteLookup.Dead.Expired -> SpiralStrings.screen_start_invitation_expired
                    InviteLookup.Dead.UsedUp -> SpiralStrings.screen_start_invitation_used_up
                    InviteLookup.Dead.Unknown -> SpiralStrings.screen_start_invitation_unknown
                }
            ),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = colors.text,
        )
    }
}

/** A card on the start screen's blue, for what is said of an invitation. */
private fun Modifier.startCard(colors: SpiralStartColors): Modifier {
    val shape = RoundedCornerShape(SpiralRadius.listCard)
    return fillMaxWidth()
        .background(colors.banner, shape)
        .border(0.5.dp, colors.bannerBorder, shape)
        .padding(horizontal = 16.dp, vertical = 12.dp)
}

@Composable
private fun CardIcon(icon: ImageVector, colors: SpiralStartColors) {
    Box(
        modifier = Modifier
            .size(avatarSize)
            .background(colors.frostedButton, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.text,
        )
    }
}

private val avatarSize = 40.dp
