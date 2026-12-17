/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.verification

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.libraries.designsystem.atomic.molecules.IconTitleSubtitleMolecule
import io.element.android.libraries.designsystem.components.BigIcon
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.ReservedSlot
import io.element.android.libraries.designsystem.text.forMatrixId
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** The verification page (W5 § 6), laid out as Element's own: the header, what to compare, the buttons at the bottom. */
@Composable
fun VerificationView(
    state: VerificationState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val step = state.step
    // While the keys are exchanged (iOS's text asks for it there), and over the emojis, whose comparison may have ended elsewhere
    if (step.canPull()) {
        PullToRefreshBox(
            modifier = modifier,
            isRefreshing = state.isRefreshing,
            onRefresh = { state.eventSink(VerificationEvent.Refresh) },
        ) {
            VerificationPage(state = state, onBackClick = onBackClick)
        }
    } else {
        VerificationPage(state = state, onBackClick = onBackClick, modifier = modifier)
    }
    state.alert?.let {
        ErrorDialog(
            content = stringResource(CommonStrings.error_unknown),
            onSubmit = { state.eventSink(VerificationEvent.ClearAlert) },
        )
    }
}

/**
 * The header, what to compare, then the buttons, in one scroll: «They match» comes after the seven emojis, so it can't be reached
 * before all of them were on screen, on a small phone or in a large font. Where it all fits, the buttons stand at the bottom.
 */
@Composable
private fun VerificationPage(
    state: VerificationState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_verification_detail_title),
                navigationIcon = { BackButton(onClick = onBackClick) },
            )
        },
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = maxHeight)
                    .padding(PAGE_PADDING),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Header(state)
                    Content(state.step)
                }
                // As high as the two buttons of the comparison in every step, so that what is above never moves
                ReservedSlot(
                    candidates = persistentListOf({ Buttons(state) }, { TwoButtonsOfTheSameHeight() }),
                    modifier = Modifier.padding(top = PAGE_PADDING),
                )
            }
        }
    }
}

@Composable
private fun Header(state: VerificationState) {
    val step = state.step
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconTitleSubtitleMolecule(
            modifier = Modifier.padding(bottom = 8.dp),
            iconStyle = step.iconStyle(),
            title = stringResource(step.title()),
            subTitle = stringResource(step.subtitle()),
        )
        // Its place is kept until the first read says who asks
        ReservedSlot(
            persistentListOf(
                { state.requester?.let { Requester(it) } },
                { Requester(VerificationRequester(userId = "@", deviceId = "-")) },
            )
        )
    }
}

@Composable
private fun Requester(requester: VerificationRequester) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .background(ElementTheme.colors.bgSubtleSecondary, CircleShape)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = requester.userId,
                style = ElementTheme.typography.fontBodyMdMedium.forMatrixId(),
                color = ElementTheme.colors.textPrimary,
                textAlign = TextAlign.Center,
            )
            requester.deviceId?.takeIf { it.isNotEmpty() }?.let { deviceId ->
                Text(
                    text = deviceId,
                    style = ElementTheme.typography.fontBodySmRegular.copy(fontFamily = FontFamily.Monospace).forMatrixId(),
                    color = ElementTheme.colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun Content(step: VerificationStep) {
    when (step) {
        VerificationStep.Loading,
        VerificationStep.Waiting -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 32.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
        is VerificationStep.Review -> Comparison(step.emojis)
        is VerificationStep.Confirming -> Comparison(step.emojis)
        is VerificationStep.Rejecting -> Comparison(step.emojis)
        else -> Unit
    }
}

@Composable
private fun Comparison(emojis: ImmutableList<VerificationEmoji>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp),
        // Tight enough that the seven fit on a phone above the buttons, as on iOS
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // The agent can't compare: the owner does, with the requester, elsewhere
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ElementTheme.colors.bgSubtleSecondary, RoundedCornerShape(SpiralRadius.block))
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = CompoundIcons.InfoSolid(),
                contentDescription = null,
                tint = ElementTheme.colors.iconTertiary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = stringResource(SpiralStrings.screen_verification_detail_warning),
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
        // Four, then three, in the order they are compared in
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            emojis.chunked(EMOJIS_PER_ROW).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    row.forEach { EmojiItem(it) }
                }
            }
        }
    }
}

@Composable
private fun EmojiItem(emoji: VerificationEmoji) {
    Column(
        modifier = Modifier.widthIn(max = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            modifier = Modifier.semantics { hideFromAccessibility() },
            text = emoji.glyph,
            style = ElementTheme.typography.fontHeadingXlBold,
        )
        Text(
            text = emoji.nameRes?.let { stringResource(it) } ?: emoji.wireName,
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
            overflow = TextOverflow.Visible,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Buttons(state: VerificationState) {
    val step = state.step
    val eventSink = state.eventSink
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        when (step) {
            VerificationStep.Loading,
            VerificationStep.Waiting -> OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                text = stringResource(CommonStrings.action_retry),
                enabled = step == VerificationStep.Waiting && !state.isRefreshing,
                onClick = { eventSink(VerificationEvent.Refresh) },
            )
            is VerificationStep.Review,
            is VerificationStep.Confirming,
            is VerificationStep.Rejecting -> {
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    text = stringResource(SpiralStrings.screen_verification_detail_action_match),
                    enabled = step is VerificationStep.Review,
                    showProgress = step is VerificationStep.Confirming,
                    onClick = { eventSink(VerificationEvent.Confirm) },
                )
                TextButton(
                    modifier = Modifier.fillMaxWidth(),
                    text = stringResource(SpiralStrings.screen_verification_detail_action_mismatch),
                    enabled = step is VerificationStep.Review,
                    showProgress = step is VerificationStep.Rejecting,
                    onClick = { eventSink(VerificationEvent.Reject) },
                )
            }
            VerificationStep.AwaitingRemote,
            VerificationStep.Confirmed,
            VerificationStep.Rejected,
            is VerificationStep.Cancelled -> Button(
                modifier = Modifier.fillMaxWidth(),
                text = stringResource(CommonStrings.action_done),
                onClick = { eventSink(VerificationEvent.Done) },
            )
            VerificationStep.Failed -> {
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    text = stringResource(CommonStrings.action_retry),
                    onClick = { eventSink(VerificationEvent.Refresh) },
                )
                TextButton(
                    modifier = Modifier.fillMaxWidth(),
                    text = stringResource(CommonStrings.action_dismiss),
                    onClick = { eventSink(VerificationEvent.Done) },
                )
            }
        }
    }
}

/** Measured only: the height the bottom keeps. */
@Composable
private fun TwoButtonsOfTheSameHeight() {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Button(modifier = Modifier.fillMaxWidth(), text = stringResource(SpiralStrings.screen_verification_detail_action_match), onClick = {})
        TextButton(modifier = Modifier.fillMaxWidth(), text = stringResource(SpiralStrings.screen_verification_detail_action_mismatch), onClick = {})
    }
}

@Composable
private fun VerificationStep.iconStyle(): BigIcon.Style = when (this) {
    VerificationStep.Loading,
    VerificationStep.Waiting -> BigIcon.Style.Default(CompoundIcons.LockSolid())
    is VerificationStep.Review,
    is VerificationStep.Confirming,
    is VerificationStep.Rejecting -> BigIcon.Style.Default(CompoundIcons.ReactionSolid())
    VerificationStep.AwaitingRemote,
    VerificationStep.Confirmed -> BigIcon.Style.SuccessSolid
    VerificationStep.Rejected,
    is VerificationStep.Cancelled,
    VerificationStep.Failed -> BigIcon.Style.AlertSolid
}

private fun VerificationStep.title(): Int = when (this) {
    VerificationStep.Loading -> SpiralStrings.screen_verification_detail_loading_title
    VerificationStep.Waiting -> SpiralStrings.screen_verification_detail_waiting_title
    is VerificationStep.Review,
    is VerificationStep.Confirming,
    is VerificationStep.Rejecting -> SpiralStrings.screen_verification_detail_compare_title
    VerificationStep.AwaitingRemote -> SpiralStrings.screen_verification_detail_awaiting_title
    VerificationStep.Confirmed -> SpiralStrings.screen_verification_detail_confirmed_title
    VerificationStep.Rejected,
    is VerificationStep.Cancelled -> SpiralStrings.screen_verification_detail_cancelled_title
    VerificationStep.Failed -> CommonStrings.common_error
}

private fun VerificationStep.subtitle(): Int = when (this) {
    VerificationStep.Loading -> SpiralStrings.screen_verification_detail_loading_subtitle
    VerificationStep.Waiting -> SpiralStrings.screen_verification_detail_waiting_subtitle
    is VerificationStep.Review,
    is VerificationStep.Confirming,
    is VerificationStep.Rejecting -> SpiralStrings.screen_verification_detail_compare_subtitle
    VerificationStep.AwaitingRemote -> SpiralStrings.screen_verification_detail_awaiting_subtitle
    VerificationStep.Confirmed -> SpiralStrings.screen_verification_detail_confirmed_subtitle
    VerificationStep.Rejected -> SpiralStrings.screen_verification_detail_rejected_subtitle
    is VerificationStep.Cancelled -> if (hasCode) {
        SpiralStrings.screen_verification_detail_cancelled_remote_subtitle
    } else {
        SpiralStrings.screen_verification_detail_cancelled_subtitle
    }
    VerificationStep.Failed -> CommonStrings.error_unknown
}

private const val EMOJIS_PER_ROW = 4

private val PAGE_PADDING = 20.dp

@PreviewsDayNight
@Composable
internal fun VerificationViewPreview(@PreviewParameter(VerificationStatePreviewParam::class) state: VerificationState) = ElementPreview {
    VerificationView(state = state, onBackClick = {})
}
