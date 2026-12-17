/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralcall.impl.registry.WaitingRing
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The call parked behind this one, under the header (iOS `NativeCallHeldCallPill`): «Marta on hold · Swap», one tap swaps.
 * At least 48 dp tall; one line, the name cut before «Swap» is.
 */
@Composable
internal fun HeldCallPill(held: HeldCall, onSwap: () -> Unit, modifier: Modifier = Modifier) {
    val colors = callColors()
    val description = stringResource(SpiralStrings.a11y_native_call_swap_to_held_call, held.title)
    Row(
        modifier = modifier
            .widthIn(max = 480.dp)
            .heightIn(min = 48.dp)
            .background(colors.control, RoundedCornerShape(percent = 50)) // raw: iOS's call shapes
            .clickable(onClick = onSwap)
            .padding(horizontal = 16.dp)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick {
                    onSwap()
                    true
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(imageVector = CompoundIcons.Pause(), contentDescription = null, tint = colors.controlIcon, modifier = Modifier.size(16.dp))
        Text(
            text = stringResource(SpiralStrings.screen_native_call_held_call_pill, held.title),
            style = ElementTheme.typography.fontBodySmRegular,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Text(
            text = stringResource(SpiralStrings.screen_native_call_swap),
            style = ElementTheme.typography.fontBodySmMedium,
            color = colors.ink,
            maxLines = 1,
        )
    }
}

/**
 * A ring during this call, while the screen is in front (W7 § 8.4; on iPhone the system draws it): who calls and how, Decline
 * on the start side and Accept on the end side, as the ring screen has them. At large text the buttons go under the words, so
 * a name is never broken inside a word. TalkBack hears it arrive.
 */
@Composable
internal fun WaitingRingBanner(ring: WaitingRing, onDecline: () -> Unit, onAccept: () -> Unit, modifier: Modifier = Modifier) {
    val colors = callColors()
    val isLargeText = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
    val shape = RoundedCornerShape(24.dp) // raw: iOS's call shapes
    val container = modifier
        .fillMaxWidth()
        .background(colors.control, shape)
        .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
    if (isLargeText) {
        Column(modifier = container, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RingCaller(ring)
            RingButtons(ring, onDecline, onAccept, Modifier.align(Alignment.End))
        }
    } else {
        Row(modifier = container, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RingCaller(ring, Modifier.weight(1f))
            RingButtons(ring, onDecline, onAccept)
        }
    }
}

/** The caller's avatar, then their name and the kind of call. */
@Composable
private fun RingCaller(ring: WaitingRing, modifier: Modifier = Modifier) {
    val colors = callColors()
    val kind = stringResource(if (ring.isVideo) SpiralStrings.screen_native_call_incoming_video else SpiralStrings.screen_native_call_incoming_voice)
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Avatar(
        avatarData = AvatarData(id = ring.id, name = ring.title, url = ring.avatarUrl, size = AvatarSize.RoomListItem),
        avatarType = AvatarType.User,
    )
    Column(modifier = Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Text(
            text = ring.title,
            style = ElementTheme.typography.fontBodyLgMedium.copy(lineBreak = LineBreak.Heading),
            color = colors.ink,
        )
        Text(text = kind, style = ElementTheme.typography.fontBodySmRegular, color = colors.secondaryInk)
    }
    }
}

@Composable
private fun RingButtons(ring: WaitingRing, onDecline: () -> Unit, onAccept: () -> Unit, modifier: Modifier = Modifier) {
    val colors = callColors()
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    FilledIconButton(
        onClick = onDecline,
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.hangUp, contentColor = colors.onSolid),
        modifier = Modifier.size(48.dp),
    ) {
        Icon(imageVector = CompoundIcons.EndCall(), contentDescription = stringResource(CommonStrings.action_decline))
    }
    FilledIconButton(
        onClick = onAccept,
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.answer, contentColor = colors.onSolid),
        modifier = Modifier.size(48.dp),
    ) {
        Icon(
            imageVector = if (ring.isVideo) CompoundIcons.VideoCallSolid() else CompoundIcons.VoiceCallSolid(),
            contentDescription = stringResource(CommonStrings.action_accept),
        )
    }
    }
}

/** From here on a banner puts its buttons under its words. */
private const val LARGE_TEXT_SCALE = 1.5f
