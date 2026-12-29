/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.ftue.impl.sessionverification.choosemode.ChooseSelfVerificationModeState
import io.element.android.features.ftue.impl.sessionverification.choosemode.ChooseSelfVerificationModeStatePreviewParam
import io.element.android.features.ftue.impl.sessionverification.choosemode.aButtonsState
import io.element.android.features.ftue.impl.sessionverification.choosemode.aChooseSelfVerificationModeState
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.spiralReadableWidth
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.matrix.api.encryption.RecoveryKeyException
import io.element.android.libraries.matrix.ui.components.accountinfo.AccountInfoCard
import io.element.android.libraries.matrix.ui.components.accountinfo.AccountInfoCardMode
import io.element.android.libraries.matrix.ui.components.accountinfo.AccountInfoCardState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.ui.utils.a11y.isTalkbackActive
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** A quick answer must not flash the placeholders (W10 § 1 rule 3). */
internal val PLACEHOLDER_DELAY = 250.milliseconds
private const val SHIMMER_MILLIS = 900
internal const val SHIMMER_ALPHA = 0.5f
private val barHeight = 10.dp

/** The block at the bottom, the methods and the link or their placeholders, for the test of its height. */
internal const val IDENTITY_METHODS_TAG = "spiral_identity-methods"

/**
 * How this device confirms that it is the person's (W10 § 3.4, iOS `IdentityConfirmationScreen`): a small lock, the title, a sentence and
 * "Learn more" at the top; at the bottom the methods this account has, as rows of one card, then "No device or recovery key?" as a link;
 * Sign out in the app bar, which asks first. Upstream's presenter, state and routes stay: each row is one of the node's callbacks. While
 * the methods are read, both rows and the link stand as placeholders of their final size, one "Loading…" to a screen reader. Back
 * leaves the app, as upstream's page does: the first run has no way back, and the person has to be able to leave.
 */
@Composable
internal fun SpiralIdentityConfirmationView(
    state: ChooseSelfVerificationModeState,
    onUseAnotherDevice: () -> Unit,
    onUseRecoveryKey: () -> Unit,
    onResetKey: () -> Unit,
    onLearnMore: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activity = LocalActivity.current
    BackHandler {
        activity?.finish()
    }
    // A dialog closes when the activity is recreated (W10 § 1 rule 14)
    var isAskingToSignOut by remember { mutableStateOf(false) }
    val methods = (state.buttonsState as? AsyncData.Success)?.data
    Scaffold(
        modifier = modifier,
        containerColor = ElementTheme.colors.bgCanvasDefault,
        topBar = {
            TopAppBar(
                title = {},
                actions = {
                    TextButton(
                        text = stringResource(SpiralStrings.screen_identity_confirmation_sign_out_spiral),
                        onClick = { isAskingToSignOut = true },
                    )
                },
            )
        },
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val pageHeight = maxHeight
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = pageHeight)
                    .padding(horizontal = 24.dp)
                    .padding(top = 8.dp, bottom = 16.dp)
                    .spiralReadableWidth(),
            ) {
                Header(hasMethods = methods == null || methods.hasConfirmationOptions, onLearnMore = onLearnMore)
                // The account being confirmed, as Element's page names it, with one account on the phone too (1.0.5, iOS Q9 «Завжди»)
                Spacer(modifier = Modifier.height(24.dp))
                AccountInfoCard(AccountInfoCardState(matrixUser = state.currentUser, mode = AccountInfoCardMode.Simple))
                // At least 32 dp between the account and the methods, also when the page scrolls (a large font, a short or landscape phone)
                Spacer(modifier = Modifier.height(32.dp))
                Spacer(modifier = Modifier.weight(1f))
                if (methods != null) {
                    Methods(
                        methods = methods,
                        onUseAnotherDevice = onUseAnotherDevice,
                        onUseRecoveryKey = onUseRecoveryKey,
                        onResetKey = onResetKey,
                    )
                } else {
                    MethodsPlaceholder()
                }
            }
        }
    }
    // The key's own page was left before its recovery failed: what it would have said is said here
    if (state.recoveryFailure != null) {
        val isKeyRefused = state.recoveryFailure is RecoveryKeyException.KeyRefused
        ErrorDialog(
            title = stringResource(
                if (isKeyRefused) SpiralStrings.screen_recovery_key_confirm_error_title_spiral else CommonStrings.common_something_went_wrong
            ),
            content = stringResource(
                if (isKeyRefused) {
                    SpiralStrings.screen_recovery_key_confirm_error_content_spiral
                } else {
                    SpiralStrings.screen_recovery_key_unknown_description_spiral
                }
            ),
            onSubmit = state.onRecoveryFailureSaid,
        )
    }
    if (isAskingToSignOut) {
        ConfirmationDialog(
            title = stringResource(SpiralStrings.screen_identity_confirmation_sign_out_title_spiral),
            content = stringResource(SpiralStrings.screen_identity_confirmation_sign_out_content_spiral),
            submitText = stringResource(SpiralStrings.screen_identity_confirmation_sign_out_submit_spiral),
            destructiveSubmit = true,
            onSubmitClick = {
                isAskingToSignOut = false
                onSignOut()
            },
            onDismiss = { isAskingToSignOut = false },
        )
    }
}

/** The lock in the accent, the title, the sentence and "Learn more"; the sentence says "below" only when something is below. */
@Composable
private fun Header(
    hasMethods: Boolean,
    onLearnMore: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Icon(
            imageVector = CompoundIcons.LockSolid(),
            contentDescription = null,
            tint = ElementTheme.colors.iconAccentPrimary,
            modifier = Modifier.size(32.dp),
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(SpiralStrings.screen_identity_confirmation_title_spiral),
            style = ElementTheme.typography.fontHeadingLgBold,
            color = ElementTheme.colors.textPrimary,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(
                if (hasMethods) {
                    SpiralStrings.screen_identity_confirmation_subtitle_spiral
                } else {
                    SpiralStrings.screen_identity_confirmation_subtitle_no_methods_spiral
                }
            ),
            style = ElementTheme.typography.fontBodyLgRegular,
            color = ElementTheme.colors.textSecondary,
        )
        Spacer(modifier = Modifier.height(4.dp))
        LinkText(text = stringResource(CommonStrings.action_learn_more), onClick = onLearnMore)
    }
}

/** The rows of the methods the account has, none of them disabled, and the link that resets. */
@Composable
private fun Methods(
    methods: ChooseSelfVerificationModeState.ButtonsState,
    onUseAnotherDevice: () -> Unit,
    onUseRecoveryKey: () -> Unit,
    onResetKey: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(IDENTITY_METHODS_TAG),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (methods.hasConfirmationOptions) {
            MethodsCard {
                if (methods.canUseAnotherDevice) {
                    MethodRow(
                        title = stringResource(SpiralStrings.screen_identity_confirmation_use_another_device_spiral),
                        icon = CompoundIcons.Mobile(),
                        onClick = onUseAnotherDevice,
                    )
                }
                if (methods.canUseAnotherDevice && methods.canUseRecoveryKey) {
                    RowDivider()
                }
                if (methods.canUseRecoveryKey) {
                    MethodRow(
                        title = stringResource(SpiralStrings.screen_identity_confirmation_use_recovery_key_spiral),
                        icon = CompoundIcons.Key(),
                        onClick = onUseRecoveryKey,
                        isBusy = methods.isUsingRecoveryKey,
                    )
                }
            }
        }
        LinkText(text = stringResource(SpiralStrings.screen_identity_confirmation_cannot_confirm_spiral), onClick = onResetKey)
    }
}

/**
 * Both rows and the link as they will be, their words hidden under bars and their icons grey, so that the card has its final height at
 * every font size and nothing moves when the methods come; seen after [PLACEHOLDER_DELAY]. One "Loading…" to a screen reader.
 */
@Composable
private fun MethodsPlaceholder() {
    val label = stringResource(CommonStrings.common_loading)
    val isShown = isPastPlaceholderDelay()
    val shimmer = shimmerAlpha()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = label
                testTag = IDENTITY_METHODS_TAG
            }
            .alpha(if (isShown) 1f else 0f)
            .graphicsLayer { alpha = shimmer.value },
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        MethodsCard {
            MethodRow(
                title = stringResource(SpiralStrings.screen_identity_confirmation_use_another_device_spiral),
                icon = CompoundIcons.Mobile(),
                onClick = null,
            )
            RowDivider()
            MethodRow(
                title = stringResource(SpiralStrings.screen_identity_confirmation_use_recovery_key_spiral),
                icon = CompoundIcons.Key(),
                onClick = null,
            )
        }
        LinkText(text = stringResource(SpiralStrings.screen_identity_confirmation_cannot_confirm_spiral), onClick = null)
    }
}

@Composable
private fun MethodsCard(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(SpiralRadius.listCard)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ElementTheme.colors.bgSubtleSecondary, shape),
    ) {
        content()
    }
}

/**
 * A method: the icon in the accent, the title and a chevron (iOS's `MethodRow`); at least 64 dp high. With no [onClick] it is its own
 * placeholder: the same layout, the icon and chevron grey and the title's words hidden under a bar. A busy one can't be tapped and has a
 * spinner in the chevron's place.
 */
@Composable
private fun MethodRow(
    title: String,
    icon: ImageVector,
    onClick: (() -> Unit)?,
    isBusy: Boolean = false,
) {
    val isPlaceholder = onClick == null
    // The canvas's placeholder grey is the card's own: on the card, the quietest icon grey (iOS's redacted greys)
    val placeholder = ElementTheme.colors.iconQuaternary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .then(if (onClick != null) Modifier.clickable(enabled = !isBusy, role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isPlaceholder) {
            Spacer(
                modifier = Modifier
                    .size(24.dp)
                    .background(placeholder, CircleShape)
            )
        } else {
            Icon(imageVector = icon, contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary)
        }
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = title,
            style = ElementTheme.typography.fontBodyLgRegular,
            color = if (isPlaceholder) Color.Transparent else ElementTheme.colors.textPrimary,
            modifier = Modifier
                .weight(1f)
                .then(if (isPlaceholder) Modifier.hiddenUnderBar(placeholder) else Modifier),
        )
        Spacer(modifier = Modifier.width(8.dp))
        if (isBusy) {
            val loading = stringResource(CommonStrings.common_loading)
            // Cleared, as a progress of its own is an element of its own to a screen reader
            Box(modifier = Modifier.clearAndSetSemantics { contentDescription = loading }.padding(2.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), color = ElementTheme.colors.iconSecondary, strokeWidth = 2.dp)
            }
        } else {
            Icon(
                imageVector = CompoundIcons.ChevronRight(),
                contentDescription = null,
                tint = if (isPlaceholder) placeholder else ElementTheme.colors.iconTertiary,
            )
        }
    }
}

@Composable
private fun RowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 56.dp),
        color = ElementTheme.colors.borderInteractiveSecondary,
    )
}

/** A text button that reads as a link, in the accent, at least 48 dp high; with no [onClick] a placeholder of the same size. */
@Composable
private fun LinkText(
    text: String,
    onClick: (() -> Unit)?,
) {
    val placeholder = ElementTheme.colors.placeholderBackground
    Text(
        text = text,
        style = ElementTheme.typography.fontBodyLgMedium,
        color = if (onClick == null) Color.Transparent else ElementTheme.colors.textActionAccent,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .then(
                if (onClick != null) {
                    // Note: there is no Role.Link, so Role.Button, as upstream's "Learn more"
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier.hiddenUnderBar(placeholder)
                }
            )
            .padding(vertical = 12.dp),
    )
}

/** A bar over the middle of the text's first line, rounded; the text itself is drawn transparent. */
private fun Modifier.hiddenUnderBar(color: Color): Modifier = drawWithContent {
    val height = barHeight.toPx()
    val lineHeight = size.height
    drawRoundRect(
        color = color,
        topLeft = Offset(0f, (lineHeight - height) / 2),
        size = Size(size.width * 0.7f, height),
        cornerRadius = CornerRadius(height / 2),
    )
}

/** Whether [PLACEHOLDER_DELAY] has passed since this first came; at once in a preview. */
@Composable
internal fun isPastPlaceholderDelay(): Boolean {
    val isImmediate = LocalInspectionMode.current
    var isPast by remember { mutableStateOf(isImmediate) }
    LaunchedEffect(Unit) {
        delay(PLACEHOLDER_DELAY)
        isPast = true
    }
    return isPast
}

/**
 * The placeholders' alpha: still and full in a preview, under TalkBack and with the system's animations off (W10 § 1 rule 9), else
 * between [SHIMMER_ALPHA] and 1. Compose would skip an infinite animation to its target with animations off, which would freeze the
 * placeholders half seen; the setting is read here instead, and the target is 1 as well.
 */
@Composable
internal fun shimmerAlpha(): State<Float> {
    val context = LocalContext.current
    val areAnimationsOff = remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    if (LocalInspectionMode.current || isTalkbackActive() || areAnimationsOff) return remember { mutableFloatStateOf(1f) }
    return rememberInfiniteTransition(label = "shimmer").animateFloat(
        initialValue = SHIMMER_ALPHA,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(SHIMMER_MILLIS, easing = LinearEasing), RepeatMode.Reverse),
        label = "shimmer",
    )
}

internal class SpiralChooseSelfVerificationModeStatePreviewParam : PreviewParameterProvider<ChooseSelfVerificationModeState> {
    override val values = ChooseSelfVerificationModeStatePreviewParam().values +
        aChooseSelfVerificationModeState(buttonsState = AsyncData.Success(aButtonsState(isUsingRecoveryKey = true)))
}

@PreviewsDayNight
@Composable
internal fun SpiralIdentityConfirmationViewPreview(
    @PreviewParameter(SpiralChooseSelfVerificationModeStatePreviewParam::class) state: ChooseSelfVerificationModeState
) = ElementPreview {
    SpiralIdentityConfirmationView(
        state = state,
        onUseAnotherDevice = {},
        onUseRecoveryKey = {},
        onResetKey = {},
        onLearnMore = {},
        onSignOut = {},
    )
}
