/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.roomlist.RoomListContentState
import io.element.android.features.home.impl.roomlist.SecurityBannerState
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Surface
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.matrix.api.encryption.RecoveryState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/** The banners over the list, one at a time, the first that applies. Element's other two, the new sound and the account swipe, are off. */
enum class ChatsBanner {
    SetUpRecovery,
    ConfirmRecoveryKey,
    FullScreenIntentPermission,
    BatteryOptimization,
}

internal fun SecurityBannerState.toChatsBanner(): ChatsBanner? = when (this) {
    SecurityBannerState.SetUpRecovery -> ChatsBanner.SetUpRecovery
    SecurityBannerState.RecoveryKeyConfirmation -> ChatsBanner.ConfirmRecoveryKey
    SecurityBannerState.None -> null
}

internal fun RoomListContentState.Rooms.toChatsBanner(): ChatsBanner? = securityBannerState.toChatsBanner() ?: when {
    fullScreenIntentPermissionsState.shouldDisplayBanner -> ChatsBanner.FullScreenIntentPermission
    batteryOptimizationState.shouldDisplayBanner -> ChatsBanner.BatteryOptimization
    else -> null
}

internal val ChatsBanner.isRecovery: Boolean
    get() = this == ChatsBanner.SetUpRecovery || this == ChatsBanner.ConfirmRecoveryKey

/**
 * The recovery state says there is no card to show: recovery is set up, or not known yet. Element's list says no card also while
 * sync isn't running (WAITING_FOR_SYNC, every time the server can't be reached), and for a moment when its answer comes after this
 * state's; neither means the card should go.
 */
internal val RecoveryState.saysNoRecoveryBanner: Boolean
    get() = this == RecoveryState.ENABLED || this == RecoveryState.UNKNOWN

/** The banner of a content that has a place for one, see [hasBannerPlace]. */
internal val ChatsContentState.shownBanner: ChatsBanner?
    get() = (this as? ChatsContentState.Rooms)?.banner ?: (this as? ChatsContentState.Empty)?.banner

/** Not the waiting, the placeholders nor no matches. */
internal val ChatsContentState.hasBannerPlace: Boolean
    get() = this is ChatsContentState.Rooms || this is ChatsContentState.Empty

/**
 * The recovery card shown before, [held], in place of the banner Element's list has now, unless that is a recovery card itself: the
 * card doesn't go and come back, and the rows under it don't jump twice, when the server can't be reached for a while (2026-12-13).
 */
internal fun ChatsContentState.holdingRecoveryBanner(held: ChatsBanner?): ChatsContentState = when {
    held == null -> this
    this is ChatsContentState.Rooms && banner?.isRecovery != true -> copy(banner = held)
    this is ChatsContentState.Empty && banner?.isRecovery != true -> copy(banner = held)
    else -> this
}

/** No recovery card, and nothing in its place, which the card may take again. */
internal fun ChatsContentState.withoutRecoveryBanner(): ChatsContentState = when {
    shownBanner?.isRecovery != true -> this
    this is ChatsContentState.Rooms -> copy(banner = null)
    this is ChatsContentState.Empty -> copy(banner = null)
    else -> this
}

/** What a banner's buttons do. */
internal enum class ChatsBannerAction {
    Primary,
    Secondary,
    Dismiss,
}

/** The banner's place, which animates every change of it, so that the rows under it don't jump. */
@Composable
internal fun ChatsBannerSlot(
    banner: ChatsBanner?,
    onAction: (ChatsBanner, ChatsBannerAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = banner,
        // The whole width, so that only the height is animated
        modifier = modifier.fillMaxWidth(),
        transitionSpec = {
            fadeIn(tween(durationMillis = HALF_DURATION_MILLIS, delayMillis = HALF_DURATION_MILLIS)) togetherWith
                fadeOut(tween(durationMillis = HALF_DURATION_MILLIS)) using
                SizeTransform { _, _ -> tween(durationMillis = 2 * HALF_DURATION_MILLIS) }
        },
        contentAlignment = Alignment.Center,
        label = "ChatsBanner",
    ) { target ->
        if (target != null) {
            ChatsBannerView(banner = target, onAction = { onAction(target, it) })
        }
    }
}

private const val HALF_DURATION_MILLIS = 150

@Composable
internal fun ChatsBannerView(
    banner: ChatsBanner,
    onAction: (ChatsBannerAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (banner) {
        ChatsBanner.SetUpRecovery -> ChatsBannerCard(
            title = stringResource(SpiralStrings.banner_set_up_recovery_title_spiral),
            description = stringResource(SpiralStrings.banner_set_up_recovery_content_spiral),
            primaryText = stringResource(SpiralStrings.banner_set_up_recovery_submit_spiral),
            onAction = onAction,
            modifier = modifier,
        )
        ChatsBanner.ConfirmRecoveryKey -> ChatsBannerCard(
            title = stringResource(SpiralStrings.confirm_recovery_key_banner_title_spiral),
            description = stringResource(SpiralStrings.confirm_recovery_key_banner_message_spiral),
            primaryText = stringResource(SpiralStrings.confirm_recovery_key_banner_primary_button_title_spiral),
            secondaryText = stringResource(SpiralStrings.confirm_recovery_key_banner_secondary_button_title_spiral),
            onAction = onAction,
            modifier = modifier,
        )
        // Spiral's own words for calls over the lock screen, not Element's (operator, 2026-12-03)
        ChatsBanner.FullScreenIntentPermission -> ChatsBannerCard(
            title = stringResource(SpiralStrings.spiral_call_full_screen_banner_title),
            description = stringResource(SpiralStrings.spiral_call_full_screen_banner_message),
            primaryText = stringResource(SpiralStrings.screen_ai_consent_prompt_allow),
            onAction = onAction,
            modifier = modifier,
        )
        ChatsBanner.BatteryOptimization -> ChatsBannerCard(
            title = stringResource(R.string.banner_battery_optimization_title_android),
            description = stringResource(R.string.banner_battery_optimization_content_android),
            primaryText = stringResource(R.string.banner_battery_optimization_submit_android),
            onAction = onAction,
            modifier = modifier,
        )
    }
}

/** Element's announcement, with a second button, and a close button that is big enough to hit. */
@Composable
private fun ChatsBannerCard(
    title: String,
    description: String,
    primaryText: String,
    onAction: (ChatsBannerAction) -> Unit,
    modifier: Modifier = Modifier,
    secondaryText: String? = null,
) {
    Surface(
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .fillMaxWidth(),
        shape = RoundedCornerShape(SpiralRadius.block),
        color = ElementTheme.colors.bgSubtleSecondary,
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 12.dp)) {
            Row {
                Text(
                    text = title,
                    style = ElementTheme.typography.fontBodyLgMedium,
                    color = ElementTheme.colors.textPrimary,
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 12.dp)
                        .semantics { heading() },
                )
                IconButton(onClick = { onAction(ChatsBannerAction.Dismiss) }) {
                    Icon(
                        imageVector = CompoundIcons.Close(),
                        contentDescription = stringResource(CommonStrings.action_close),
                        tint = ElementTheme.colors.iconPrimary,
                    )
                }
            }
            Column(modifier = Modifier.padding(end = 12.dp)) {
                Text(
                    text = description,
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    text = primaryText,
                    size = ButtonSize.MediumLowPadding,
                    onClick = { onAction(ChatsBannerAction.Primary) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (secondaryText == null) {
                    Spacer(Modifier.height(4.dp))
                } else {
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        text = secondaryText,
                        size = ButtonSize.MediumLowPadding,
                        onClick = { onAction(ChatsBannerAction.Secondary) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@PreviewsDayNight
@Composable
internal fun ChatsBannerViewPreview() = ElementPreview {
    Column {
        ChatsBanner.entries.forEach { banner ->
            ChatsBannerView(banner = banner, onAction = {})
        }
    }
}
