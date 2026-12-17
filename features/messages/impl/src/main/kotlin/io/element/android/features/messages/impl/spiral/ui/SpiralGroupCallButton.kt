/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * A group room's one call button (operator, 2026-12-12, «Меню, як на iOS»): a tap opens a menu with «Voice call» and
 * «Video call» and starts nothing by itself, so a stray tap can't ring the whole room. A 1:1 chat keeps its two
 * one-tap buttons; an ongoing call shows Join instead of either. iOS: `RoomCallControlsToolbar`.
 */
@Composable
internal fun SpiralGroupCallButton(
    canStartCall: Boolean,
    onStartCall: (isAudioCall: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Keyed on the right to call: losing it closes the menu, and getting it back never reopens it without a tap
    var isMenuShown by remember(canStartCall) { mutableStateOf(false) }
    // The menu is anchored to the button: Material places it below, on the start side, flipped in RTL
    Box(modifier) {
        IconButton(
            onClick = { isMenuShown = true },
            enabled = canStartCall,
            // TalkBack announces it as a drop-down: a tap opens a choice, it starts no call
            modifier = Modifier.semantics { role = Role.DropdownList },
        ) {
            Icon(
                imageVector = CompoundIcons.VoiceCall(),
                contentDescription = stringResource(CommonStrings.a11y_start_call),
            )
        }
        DropdownMenu(
            expanded = isMenuShown,
            onDismissRequest = { isMenuShown = false },
        ) {
            CallTypeItem(
                text = stringResource(CommonStrings.action_voice_call),
                icon = CompoundIcons.VoiceCallSolid(),
                onClick = {
                    isMenuShown = false
                    onStartCall(true)
                },
            )
            CallTypeItem(
                text = stringResource(CommonStrings.action_video_call),
                icon = CompoundIcons.VideoCallSolid(),
                onClick = {
                    isMenuShown = false
                    onStartCall(false)
                },
            )
        }
    }
}

@Composable
private fun CallTypeItem(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(text) },
        onClick = onClick,
        leadingIcon = {
            Icon(
                imageVector = icon,
                tint = ElementTheme.colors.iconSecondary,
                // The item's text is its label
                contentDescription = null,
            )
        },
    )
}

@PreviewsDayNight
@Composable
internal fun SpiralGroupCallButtonPreview() = ElementPreview {
    SpiralGroupCallButton(canStartCall = true, onStartCall = {})
}
