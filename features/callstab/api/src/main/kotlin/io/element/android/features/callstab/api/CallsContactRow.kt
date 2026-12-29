/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.api

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.text.forMatrixId
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.ui.components.forMatrixIdIfOne
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

private const val LARGE_FONT_SCALE = 1.5f

private val hasLargeFont: Boolean
    @Composable
    @ReadOnlyComposable
    get() = LocalDensity.current.fontScale >= LARGE_FONT_SCALE

/**
 * What a contact's row shows.
 *
 * @property name the name, or their handle without one.
 * @property isNameHandle [name] is their handle.
 * @property subtitle under the name: their handle, or what kind of agent they are.
 * @property isSubtitleHandle [subtitle] is their handle.
 * @property avatar their picture.
 */
@Immutable
data class CallsContactLook(
    val name: String,
    val isNameHandle: Boolean,
    val subtitle: String?,
    val isSubtitleHandle: Boolean,
    val avatar: AvatarData,
) {
    override fun toString(): String = "CallsContactLook"
}

/**
 * A person of Contacts, on their side and in the search: a tap opens their profile, the buttons at the end call them. To a screen reader it is
 * one element, with the calls as its actions. Here, as the chips are, so that a search's previews have the whole page.
 *
 * @param look what it shows.
 * @param onOpen a tap.
 * @param onCall a tap on one of the buttons.
 * @param onNamedCall a call chosen by its name by a screen reader.
 * @param modifier the modifier of the row.
 * @param isEnabled false: nothing to tap, nor calls by name. The buttons are gone, and their room is kept.
 */
@Composable
fun CallsContactRow(
    look: CallsContactLook,
    onOpen: () -> Unit,
    onCall: (isAudio: Boolean) -> Unit,
    onNamedCall: (isAudio: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    isEnabled: Boolean = true,
) {
    val voiceLabel = stringResource(CommonStrings.action_voice_call)
    val videoLabel = stringResource(CommonStrings.action_video_call)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                enabled = isEnabled,
                onClickLabel = stringResource(SpiralStrings.spiral_screen_bottom_sheet_manage_room_member_member_user_info),
                onClick = onOpen,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(look.name, look.subtitle).joinToString()
                if (isEnabled) {
                    customActions = listOf(
                        CustomAccessibilityAction(voiceLabel) {
                            onNamedCall(true)
                            true
                        },
                        CustomAccessibilityAction(videoLabel) {
                            onNamedCall(false)
                            true
                        },
                    )
                }
            }
            .testTag(TestTags.spiralContactsRow),
    ) {
        CallsContactRowLayout(
            modifier = Modifier.clearAndSetSemantics {},
            avatar = {
                Avatar(avatarData = look.avatar, avatarType = AvatarType.User, showsAgentBadge = false)
            },
            end = {
                CallButton(isAudio = true, isShown = isEnabled) { onCall(true) }
                CallButton(isAudio = false, isShown = isEnabled) { onCall(false) }
            },
        ) {
            Text(
                text = look.name,
                style = ElementTheme.typography.fontBodyLgMedium.let { if (look.isNameHandle) it.forMatrixId() else it.forMatrixIdIfOne(look.name) },
                color = ElementTheme.colors.textPrimary,
                maxLines = if (hasLargeFont) 4 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            look.subtitle?.let { subtitle ->
                Text(
                    text = subtitle,
                    style = ElementTheme.typography.fontBodyMdRegular.let { if (look.isSubtitleHandle) it.forMatrixId() else it },
                    color = ElementTheme.colors.textSecondary,
                    maxLines = if (hasLargeFont) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CallButton(isAudio: Boolean, isShown: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = isShown, modifier = Modifier.alpha(if (isShown) 1f else 0f)) {
        Icon(
            imageVector = if (isAudio) CompoundIcons.VoiceCall() else CompoundIcons.VideoCall(),
            // The row has it among its actions
            contentDescription = null,
            tint = ElementTheme.colors.iconSecondary,
        )
    }
}
