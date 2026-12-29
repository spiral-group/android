/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.language.languageName
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantStageState
import io.element.android.features.spiralcall.impl.ui.assistants.STACKED_BELOW_DP
import io.element.android.features.spiralcall.impl.ui.assistants.role
import io.element.android.features.spiralcall.impl.ui.assistants.windowHeight
import io.element.android.features.spiralcall.impl.ui.assistants.withoutRole
import io.element.android.features.spiralcall.impl.ui.assistants.words
import io.element.android.features.spiralcall.impl.ui.voice.FaceInAura
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The call with my assistant alone is its page (iOS question 383, `NativeCallPortraitLayout`): its face large, in the Aura of its
 * voice; its name, and its role quietly under it; the call's line, then what the Aura can't show. No pill, no translation button and no
 * others, as the page is all about it. Everything has its place from the first frame. Our own picture, when it is on, stands in the corner; a
 * tap there swaps them, and the assistant is in the corner, in its Aura.
 */
@Composable
internal fun AssistantStage(
    state: CallScreenState,
    stage: AssistantStageState,
    tile: CornerTileHand,
    elapsedRealtime: () -> Long,
    modifier: Modifier = Modifier,
    /** How many pixels of the foot something covers for a moment. */
    coveredBelow: Int = 0,
    video: @Composable (VideoSource, VideoLook, Modifier) -> Unit,
) {
    val isOwnLarge = tile.isOwnLarge(state)
    Box(modifier = modifier) {
        SwapFade(isOwnLarge) { isLarge -> if (isLarge) OwnPicture(state, video = video) else AssistantPage(state, stage, elapsedRealtime) }
        // The tile stands under it, not over it; a phone on its side has no height for both, and room beside it
        val isLow = windowHeight() < LOW_WINDOW
        if (isOwnLarge && isLow) LineOverPicture(state, stage, Modifier.align(Alignment.TopCenter))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (isOwnLarge && !isLow) LineOverPicture(state, stage)
            state.localVideo?.let { own ->
                CornerTile(
                    state = tile,
                    home = TileCorner.TopEnd,
                    // As far inside the frame of one's own picture as from the page's edges
                    margin = if (isOwnLarge) DpSize(28.dp, 20.dp) else DpSize(16.dp, 8.dp),
                    size = PAGE_TILE,
                    description = if (isOwnLarge) state.title else stringResource(CommonStrings.common_you),
                    onSwap = if (tile.canSwap(state)) tile::swap else null,
                    coveredBelow = coveredBelow,
                ) {
                    SwapFade(isOwnLarge) { isLarge -> if (isLarge) PeerTile(state, video = video) else OwnTile(state, own, video = video) }
                }
            }
        }
    }
}

/** The page and one's own picture change places in a cross-fade (iOS's `spring(duration: 0.35, bounce: 0)`). */
@Composable
private fun SwapFade(isOwnLarge: Boolean, content: @Composable (Boolean) -> Unit) = AnimatedContent(
    targetState = isOwnLarge,
    transitionSpec = { fadeIn(spring(stiffness = SWAP_STIFFNESS)) togetherWith fadeOut(spring(stiffness = SWAP_STIFFNESS)) using null },
    label = "swap",
    modifier = Modifier.fillMaxSize(),
) { content(it) }

/** One's own picture large, as a video call's. */
@Composable
private fun OwnPicture(state: CallScreenState, modifier: Modifier = Modifier, video: @Composable (VideoSource, VideoLook, Modifier) -> Unit) {
    val you = stringResource(CommonStrings.common_you)
    Box(
        modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(VIDEO_CORNER))
            .background(callColors().control)
            .clearAndSetSemantics { contentDescription = you },
    ) {
        // In a frame, not a surface of its own: that one doesn't fade
        state.localVideo?.let { video(it, VideoLook(mirror = state.isOwnPictureMirrored, inFrame = true), Modifier.fillMaxSize()) }
    }
}

/** What the page's line says, over one's own picture; else the badge of the interpreter, as the face it marks is in the corner. */
@Composable
private fun LineOverPicture(state: CallScreenState, stage: AssistantStageState, modifier: Modifier = Modifier) {
    val place = modifier.padding(start = 28.dp, end = 28.dp, top = 20.dp)
    if (stage.status != null || stage.isNotDelivered) {
        WhatItDoes(
            state = state,
            stage = stage,
            modifier = place.background(callColors().control, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 8.dp), // raw: iOS's call shapes
            hasDetail = false,
        )
    } else if (stage.interpretsInto != null) {
        InterpreterBadge(stage, place)
    }
}

@Composable
private fun AssistantPage(state: CallScreenState, stage: AssistantStageState, elapsedRealtime: () -> Long, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // The words scroll when they are taller than the stage. A scroll clips: the face's voice isn't in it, or has its room there
        if (windowHeight() < LOW_WINDOW) {
            // A phone on its side: beside each other
            Row(
                Modifier.padding(horizontal = 24.dp).widthIn(max = 560.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AssistantFace(state, stage, SMALL_FACE)
                AssistantLines(state, stage, elapsedRealtime, Modifier.weight(1f).verticalScroll(rememberScrollState()))
            }
        } else {
            Column(
                // As much below as above, so that the face stands where it would without
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = VOICE_REACH - RING_REACH),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AssistantFace(state, stage, FACE)
                AssistantLines(state, stage, elapsedRealtime, Modifier.fillMaxWidth().padding(top = 12.dp))
            }
        }
    }
}

@Composable
private fun AssistantFace(state: CallScreenState, stage: AssistantStageState, size: Dp) {
    Box {
        // No ring before it is here, nor once the call is over
        FaceInAura(state.peer?.userId?.takeUnless { state.isOver }, Modifier.padding(RING_REACH), magnitude = VOICE_MAGNITUDE) {
            CallAvatar(state, size = size, showsAgentBadge = false)
        }
        InterpreterBadge(stage, Modifier.align(Alignment.BottomEnd).padding(RING_REACH / 2))
    }
}

@Composable
private fun InterpreterBadge(stage: AssistantStageState, modifier: Modifier = Modifier) = AnimatedContent(
    targetState = stage.interpretsInto to stage.isInterpreterPending,
    transitionSpec = { fadeIn() togetherWith fadeOut() },
    contentAlignment = Alignment.BottomEnd,
    label = "interpreter",
    modifier = modifier,
) { (language, isPending) ->
    if (language != null) {
        TranslationBadge(
            language = language,
            // «Translation, French» (iOS `NativeCallAvatarBadge.accessibilityLabel`)
            description = stringResource(SpiralStrings.screen_native_call_assistants_job_translation) + ", " +
                languageName(language.code, LocalConfiguration.current.locales[0], language.catalogName),
            isPending = isPending,
        )
    }
}

/** As wide as its place whatever stands in it, so that a longer line doesn't move the others. */
@Composable
private fun AssistantLines(state: CallScreenState, stage: AssistantStageState, elapsedRealtime: () -> Long, modifier: Modifier = Modifier) {
    val colors = callColors()
    val starting = statusText(state.status)
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.semantics(mergeDescendants = true) {
                heading()
                if (state.title.isEmpty()) contentDescription = starting
            },
        ) {
            Text(
                text = state.title.withoutRole().ifEmpty { " " },
                style = ElementTheme.typography.fontHeadingLgBold.copy(lineBreak = LineBreak.Heading, hyphens = Hyphens.Auto),
                color = colors.ink,
                textAlign = TextAlign.Center,
            )
            state.title.role()?.let {
                Text(text = it, style = ElementTheme.typography.fontBodyLgRegular, color = colors.ink, textAlign = TextAlign.Center)
            }
        }
        Spacer(Modifier.size(8.dp))
        // The timer isn't read out as it runs; how the call comes, breaks off and ends is
        val isTold = state.status !is CallStatus.Present
        KeptPlace {
            CallLine(state, elapsedRealtime, Modifier.semantics(mergeDescendants = true) { if (isTold) liveRegion = LiveRegionMode.Polite })
            WhatItDoes(state, stage, Modifier.padding(top = LINES_TOP))
        }
    }
}

/** What the call's line can say on this page, each at its longest: one of them can wrap where another doesn't («Verbindung wird …»). */
@Composable
private fun callLines(): List<String> {
    val separator = stringResource(SpiralStrings.common_call_length_separator)
    return listOf(CallStatus.Reconnecting, CallStatus.OnHold, CallStatus.Ended(CallEnd.ConnectionLost, null), CallStatus.Ended(CallEnd.EveryoneLeft, null))
        .map { statusText(it) + separator + LONGEST_DURATION }
}

/** What the call says of itself under that line, by itself. */
@Composable
private fun callDetails(): List<String> = listOf(
    stringResource(SpiralStrings.screen_native_call_status_on_hold_detail),
    stringResource(SpiralStrings.screen_native_call_status_reconnecting_detail),
    stringResource(SpiralStrings.screen_native_call_status_connecting_detail),
)

/**
 * [content], one under another, in the place that the tallest of [callLines], and under it of [callDetails] and what the assistant does, take:
 * what changes in it moves nothing.
 */
@Composable
internal fun KeptPlace(content: @Composable () -> Unit) {
    val style = ElementTheme.typography.fontBodyMdMedium
    // Arabic letters stand higher than the style's line. A large text size gives a line to what wraps
    val lines = if (textWidth() < STACKED_BELOW_DP) 3 else 2
    val doing = with(LocalDensity.current) { style.lineHeight.toDp() } * TALLEST_LINE * lines + LINES_GAP
    Layout(
        contents = listOf(
            content,
            { for (line in callLines()) Measured(line, ElementTheme.typography.fontBodyLgRegular, Modifier.padding(start = LOCK_PLACE)) },
            { for (detail in callDetails()) Measured(detail, style) },
        ),
    ) { (shown, tallestLine, tallestDetail), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val placed = shown.map { it.measure(loose) }
        val under = maxOf(doing.roundToPx(), tallestDetail.maxOf { it.measure(loose).height }) + LINES_TOP.roundToPx()
        val width = placed.maxOf { it.width }
        layout(width, maxOf(tallestLine.maxOf { it.measure(loose).height } + under, placed.sumOf { it.height })) {
            var y = 0
            for (one in placed) {
                one.placeRelative((width - one.width) / 2, y)
                y += one.height
            }
        }
    }
}

/** For its size alone: never drawn nor read out. */
@Composable
private fun Measured(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    Text(text = text, style = style, modifier = modifier.clearAndSetSemantics {})
}

/** What it does or the limit that stopped it, then what the call says of itself, or what wasn't delivered. */
@Composable
private fun WhatItDoes(state: CallScreenState, stage: AssistantStageState, modifier: Modifier = Modifier, hasDetail: Boolean = true) {
    val status = stage.status?.takeIf { state.status is CallStatus.Present }?.words()
    val detail = if (hasDetail) detailLine(state) else null
    Column(
        modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LINES_GAP),
    ) {
        if (status != null) StageLine(status, icon = CompoundIcons.PauseSolid().takeIf { stage.isLimit })
        when {
            detail != null -> StageLine(detail)
            stage.isNotDelivered && !state.isOver -> StageLine(
                text = stringResource(SpiralStrings.screen_native_call_agent_block_not_delivered),
                icon = CompoundIcons.ErrorSolid(),
                iconTint = callColors().critical,
            )
        }
    }
}

@Composable
private fun StageLine(text: String, icon: ImageVector? = null, iconTint: Color = callColors().ink) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (icon != null) Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(16.dp))
        Text(text = text, style = ElementTheme.typography.fontBodyMdMedium, color = callColors().ink, textAlign = TextAlign.Center)
    }
}

/** «Language of the person next to you» over the sheet. */
@Composable
internal fun NeighbourLanguageSheet(state: SpokenLanguagePageState, eventSink: (CallScreenEvent) -> Unit) {
    LanguageSheet(onDismiss = { eventSink(CallScreenEvent.DismissNeighbourLanguages) }) { background ->
        NeighbourLanguagePage(state, eventSink, background = background)
    }
}

/** The same page as one's own language's, without that one in it. */
@Composable
internal fun NeighbourLanguagePage(
    state: SpokenLanguagePageState,
    eventSink: (CallScreenEvent) -> Unit,
    modifier: Modifier = Modifier,
    background: Color = ElementTheme.colors.bgCanvasDefault,
) = LanguagePage(
    state = state,
    title = stringResource(SpiralStrings.screen_native_call_assistants_neighbour_language),
    detail = stringResource(SpiralStrings.screen_native_call_assistants_pocket_detail),
    onPick = { eventSink(CallScreenEvent.PickNeighbour(it)) },
    onRetry = { eventSink(CallScreenEvent.RetryLanguages) },
    modifier = modifier,
    background = background,
)

/** iOS's page has 168 pt; a phone on its side has room for less, in any call. */
private val FACE = 168.dp
internal val SMALL_FACE = 96.dp
internal val LOW_WINDOW = 480.dp

/** What is kept round the face, and how far its voice reaches at the loudest: 1.6 times further than on another call's stage. */
private val RING_REACH = 22.dp
private val VOICE_REACH = 48.dp
private const val VOICE_MAGNITUDE = 1.6f
private const val SWAP_STIFFNESS = 322f

/** The least that holds the assistant's face in its Aura: this page's own face is large, and its corner is close to it. */
private val PAGE_TILE = DpSize(84.dp, 119.dp)
private val LINES_GAP = 4.dp
private val LINES_TOP = 6.dp

/** The lock before the call's line, and the gap after it. */
private val LOCK_PLACE = 22.dp
private const val LONGEST_DURATION = "8:08:08"
private const val TALLEST_LINE = 1.25f
