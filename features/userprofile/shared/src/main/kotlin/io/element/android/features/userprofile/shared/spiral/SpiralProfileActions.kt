/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.shared.spiral

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.spiral.SpiralActionButton
import io.element.android.libraries.designsystem.spiral.SpiralActionRow
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/**
 * The profile's Message, Call, Video and Share on Spiral's action row, as room details draw theirs: whole words, one title size for the
 * row, a hyphen only as the last resort (operator, 2026-11-30). Element's `UserProfileMainActionsSection` broke «Зателефонувати» with a
 * hyphen at 100 %; it stays for Element's own screens.
 */
@Composable
internal fun SpiralProfileActions(
    isCurrentUser: Boolean,
    canCall: Boolean,
    onShareUser: (() -> Unit)?,
    onStartDM: () -> Unit,
    onCall: (CallIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val actions = buildList {
        if (!isCurrentUser) add(ProfileAction(stringResource(CommonStrings.action_message), CompoundIcons.Chat(), onStartDM))
        if (canCall) {
            add(ProfileAction(stringResource(CommonStrings.action_call), CompoundIcons.VoiceCall()) { onCall(CallIntent.AUDIO) })
            add(ProfileAction(stringResource(CommonStrings.common_video), CompoundIcons.VideoCall()) { onCall(CallIntent.VIDEO) })
        }
        if (onShareUser != null) add(ProfileAction(stringResource(CommonStrings.action_share), CompoundIcons.ShareAndroid(), onShareUser))
    }
    if (actions.isEmpty()) return
    // What the row measures and what the buttons draw are one list
    SpiralActionRow(
        titles = actions.map { persistentListOf(it.title) }.toImmutableList(),
        // Room details' margin: the row shares its width out itself, so that the titles are as far from each other everywhere
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
    ) {
        actions.forEach { action ->
            SpiralActionButton(title = action.title, imageVector = action.icon, onClick = action.onClick)
        }
    }
}

private class ProfileAction(val title: String, val icon: ImageVector, val onClick: () -> Unit)
