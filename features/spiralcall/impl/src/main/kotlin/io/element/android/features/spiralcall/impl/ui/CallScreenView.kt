/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.annotation.VisibleForTesting
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.SeatNote
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.audio.AudioRoute
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantButtonState
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsEvent
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsNewsTold
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsPill
import io.element.android.features.spiralcall.impl.ui.assistants.AssistantsSheet
import io.element.android.features.spiralcall.impl.ui.assistants.windowHeight
import io.element.android.features.spiralcall.impl.ui.voice.FaceInAura
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.spiral.SpiralIcons
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.IconToggleButton
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay

/**
 * The 1:1 call (W7 § 2, § 9; iOS `NativeCallScreen`, laid out as the approved board D's «Дзвінок»): the minimise chevron and
 * REC on top; the stage, the peer's picture or their avatar with name, status, timer and signal; our own camera small; the
 * controls in the shape of the tab bar (AD32): microphone, camera, sound and, while the camera is on, flip, in one pill with
 * hang-up beside it. The 文A button stands at the head's end while there is something to translate (W8 § 7.2). [video] draws one
 * picture of the call (the previews a stand-in); the timer reads [elapsedRealtime].
 */
@Composable
fun CallScreenView(
    state: CallScreenState,
    onMinimise: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    elapsedRealtime: () -> Long = android.os.SystemClock::elapsedRealtime,
    /** In picture-in-picture: only the stage (K1–K3 § 6.7). */
    isInPip: Boolean = false,
    /** Where the video stage is in the window, for PiP's shape and its animation. */
    onStageBounds: (android.graphics.Rect) -> Unit = {},
    /** The account's page with one's own devices, one of which stopped the call. */
    onOpenDevices: () -> Unit = {},
    /** Where the person put the small picture, and whether they swapped the two: the hand's, kept through the floating window and back. */
    cornerTile: CornerTileHand = rememberCornerTile(state),
    video: @Composable (VideoSource, VideoLook, Modifier) -> Unit,
) {
    val group = state.group
    val assistant = state.assistants.stage
    // The assistant's page stays what it is with our camera on (iOS question 383)
    val isVideo = group?.hasVideo ?: (assistant == null && (state.remoteVideo != null || state.localVideo != null))
    if (isInPip) return PipStage(state, elapsedRealtime, modifier, video)
    // A group without pictures has its name at the stage's top: what comes over the stage is under it, never in the head
    val isSpotlight = group != null && !group.hasVideo
    // One's own picture fills the assistant's page: its name goes where a video call has it
    val hasNameInHead = isVideo || assistant != null && cornerTile.isOwnLarge(state)
    val isInHead = !isSpotlight && isHeadForWhatComes(hasName = hasNameInHead)
    // How far what the translation tells reaches over the stage's foot
    var reach by remember { mutableIntStateOf(0) }
    // A call with a picture in it is dark, the assistant's page too (iOS)
    val isDark = isVideo || assistant != null && state.localVideo != null
    CallSystemBars(isDark)
    CompositionLocalProvider(LocalCallColors provides if (isDark) CallColors.dark else null) {
        CallBackground(modifier = modifier) {
            Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
                Header(
                    state = state,
                    onMinimise = onMinimise,
                    title = if (hasNameInHead) {
                        { StatusBlock(state, elapsedRealtime, compact = true) }
                    } else {
                        null
                    },
                )
                state.heldCall?.let { held ->
                    HeldCallPill(
                        held = held,
                        onSwap = { state.eventSink(CallScreenEvent.Swap) },
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                // Over the stage's top: the call goes on behind it
                val overStage: @Composable (Modifier) -> Unit = { place -> RingOverStage(state, place.padding(horizontal = 16.dp, vertical = 8.dp)) }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        assistant != null -> AssistantStage(state, assistant, cornerTile, elapsedRealtime, Modifier.fillMaxSize(), coveredBelow = reach, video)
                        group != null && group.hasVideo -> GroupFocusStage(group, state.isOwnPictureMirrored, Modifier.fillMaxSize(), onStageBounds, video)
                        // Its name and timer are the stage's own top: what stands over it is under them
                        group != null -> GroupSpotlight(
                            group,
                            Modifier.fillMaxSize(),
                            overStage = { overStage(Modifier.align(Alignment.TopCenter)) },
                            header = { StatusBlock(state, elapsedRealtime, Modifier.fillMaxWidth()) },
                        )
                        isVideo -> VideoStage(
                            state,
                            cornerTile,
                            reach,
                            Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .onGloballyPositioned { coordinates ->
                                    val bounds = coordinates.boundsInWindow().roundToIntRect()
                                    onStageBounds(android.graphics.Rect(bounds.left, bounds.top, bounds.right, bounds.bottom))
                                },
                            video,
                        )
                        else -> Stage(state, elapsedRealtime, Modifier.align(Alignment.Center))
                    }
                    if (!isSpotlight && !isInHead) overStage(Modifier.align(Alignment.TopCenter))
                }
                // What the translation tells grows out of the pill; a ring has its say before it
                val event = state.capsule.takeIf { !isInHead && state.waitingRing == null }
                ControlsAndPill(state, event, onReach = { reach = it }, Modifier.fillMaxWidth().padding(bottom = 24.dp, start = 16.dp, end = 16.dp))
            }
            if (isInHead) InHead(state, Modifier.align(Alignment.TopCenter).systemBarsPadding().padding(horizontal = headSide(), vertical = 4.dp))
            // One for every place it can stand in, so that a phone turned on its side isn't told the same again
            state.capsule?.takeIf { state.waitingRing == null }?.let { CapsuleArrival(it, isAtEar = state.isAtEar) }
            if (state.isRoutePickerShown) RoutePicker(state)
            state.assistants.sheet?.let { sheet -> AssistantsSheet(sheet, eventSink = { state.eventSink(CallScreenEvent.Assistants(it)) }) }
            AssistantsNewsTold(state.assistants.news)
            state.spokenLanguages?.let { SpokenLanguageSheet(it, state.eventSink) }
            state.neighbourLanguages?.let { NeighbourLanguageSheet(it, state.eventSink) }
            state.alert?.let { CallAlertDialog(it, state.isCallAnywayBusy, state.eventSink, onOpenSettings, onOpenDevices) }
        }
    }
}

private val CallScreenState.isAtEar: Boolean get() = audioRoutes.selected == AudioRoute.Earpiece

/**
 * On a phone on its side the stage is too low for what comes over it: it would hide the call's name and timer, or be cut. The head has the
 * room between its two sides, also over a video's name where that has a row of its own; it stands there only for a moment.
 */
@Composable
private fun isHeadForWhatComes(hasName: Boolean): Boolean =
    windowHeight() < LOW_WINDOW && !(hasName && isNameInRow()) && screenWidth().dp - headSide() * 2 >= LEAST_IN_HEAD

/** What REC's side of the head takes, and the translate button's: the same on both, for what stands in the middle. */
@Composable
private fun headSide(): Dp = 80.dp + 30.dp * LocalDensity.current.fontScale

/** A video call's name stands in the head's row, not under it. */
@Composable
private fun isNameInRow(): Boolean = screenWidth() >= NAME_IN_ROW_DP + NAME_IN_ROW_WORDS_DP * LocalDensity.current.fontScale

/** A ring's banner, else what the translation tells. */
@Composable
private fun InHead(state: CallScreenState, modifier: Modifier = Modifier) {
    if (state.waitingRing == null) {
        CallCapsule(state.capsule, state.eventSink, modifier, Alignment.TopCenter, stageVoice = state.peer?.userId)
    } else {
        RingOverStage(state, modifier)
    }
}

@Composable
private fun RingOverStage(state: CallScreenState, modifier: Modifier = Modifier) {
    WaitingRingBanner(
        ring = state.waitingRing ?: return,
        onDecline = { state.eventSink(CallScreenEvent.DeclineWaiting) },
        onAccept = { state.eventSink(CallScreenEvent.AnswerWaiting) },
        modifier = modifier,
    )
}

/**
 * The PiP window (W7 § 9): the peer's picture filling it; without one, or while the SFU pauses it (a frozen frame in a small
 * window reads as a hung call, as a group's window already says), [PipCard]. So too until a camera's first frame: at once after the card,
 * and a moment later as the window opens, when the picture is only drawn anew. No controls: the window's own actions mute and hang up.
 */
@Composable
private fun PipStage(
    state: CallScreenState,
    elapsedRealtime: () -> Long,
    modifier: Modifier = Modifier,
    video: @Composable (VideoSource, VideoLook, Modifier) -> Unit,
) {
    val remote = state.remoteVideo.takeUnless { state.isRemoteVideoPaused }
    var isAfterCard by remember { mutableStateOf(false) }
    if (remote == null) {
        SideEffect { isAfterCard = true }
        PipCard(state, elapsedRealtime, modifier)
    } else {
        Box(modifier = modifier.fillMaxSize().background(CallColors.dark.control)) {
            val meanwhile = @Composable {
                val isDue by produceState(isAfterCard) {
                    delay(PICTURE_COMES_MS)
                    value = true
                }
                // The picture has come: from here on another speaker's follows a picture, not a card
                DisposableEffect(Unit) { onDispose { isAfterCard = false } }
                if (isDue) PipCard(state, elapsedRealtime)
            }
            video(remote, VideoLook(mirror = false, inFrame = false, meanwhile = meanwhile), Modifier.fillMaxSize())
        }
    }
}

/**
 * The way back and REC on one side, the 文A button on the other, a video call's name between them; on every phone held upright the name has a
 * row of its own under them.
 *
 * Only the screen and the text size decide it, and REC and the button keep their places while they aren't there, so neither a recording nor
 * a translation that comes or goes moves anything.
 */
@Composable
private fun Header(state: CallScreenState, onMinimise: () -> Unit, title: (@Composable () -> Unit)?) {
    val isTitleInRow = title != null && isNameInRow()
    Column {
        HeaderRow(state, onMinimise, title.takeIf { isTitleInRow })
        if (title != null && !isTitleInRow) {
            // The whole width is the name's: it stands still, whatever the status under it grows to
            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp), propagateMinConstraints = true) { title() }
        }
    }
}

@Composable
private fun HeaderRow(state: CallScreenState, onMinimise: () -> Unit, title: (@Composable () -> Unit)?) {
    val colors = callColors()
    // As wide as the button ever is, a language's code in it, where the name stands beside it
    val buttonPlace = if (title != null) 54.dp + 28.dp * LocalDensity.current.fontScale else 48.dp
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledIconButton(
            onClick = onMinimise,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.control, contentColor = colors.controlIcon),
            modifier = Modifier.size(48.dp),
        ) {
            Icon(imageVector = CompoundIcons.ChevronDown(), contentDescription = stringResource(SpiralStrings.a11y_native_call_minimize))
        }
        if (state.isRecording || title != null) RecordingBadge(isShown = state.isRecording)
        if (title != null) {
            val middle = screenWidth().dp / 2 - 8.dp - buttonPlace
            Box(modifier = Modifier.weight(1f).padding(start = 8.dp).roomAround(middle), propagateMinConstraints = true) { title() }
        } else {
            Spacer(Modifier.weight(1f))
        }
        Box(modifier = Modifier.widthIn(min = buttonPlace), contentAlignment = Alignment.CenterEnd) {
            AnimatedContent(
                targetState = state.translate,
                contentKey = { it != null },
                transitionSpec = { fadeIn() + scaleIn(initialScale = 0.8f) togetherWith fadeOut() },
                contentAlignment = Alignment.CenterEnd,
                label = "translate",
            ) { translate ->
                if (translate != null) TranslateButton(translate, state.eventSink)
            }
        }
    }
}

/** REC; while nothing records, its place alone. */
@Composable
private fun RecordingBadge(isShown: Boolean) {
    val recording = stringResource(SpiralStrings.a11y_native_call_recording)
    val colors = callColors()
    Text(
        text = stringResource(SpiralStrings.screen_native_call_recording_badge),
        style = ElementTheme.typography.fontBodySmMedium,
        color = colors.onSolid,
        modifier = Modifier
            .padding(start = 8.dp)
            .alpha(if (isShown) 1f else 0f)
            .background(colors.hangUp, RoundedCornerShape(6.dp)) // raw: iOS's call shapes
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .clearAndSetSemantics { if (isShown) contentDescription = recording },
    )
}

/** All the room there is around the screen's middle, which is [middle] before this place's end: what fills it stands still while its own words grow. */
private fun Modifier.roomAround(middle: Dp): Modifier = layout { measurable, constraints ->
    val before = constraints.maxWidth - middle.roundToPx()
    val room = (2 * minOf(before, middle.roundToPx())).coerceAtLeast(0)
    val placeable = measurable.measure(constraints.copy(minWidth = room, maxWidth = room))
    layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(before - room / 2, 0) }
}

/** The other side's avatar; while the call is still set up there is nobody to draw yet, so its place stays empty. */
@Composable
internal fun CallAvatar(state: CallScreenState, modifier: Modifier = Modifier, size: Dp = AvatarSize.IncomingCall.dp, showsAgentBadge: Boolean = true) {
    if (state.avatarId.isEmpty()) {
        Spacer(modifier.size(size))
    } else {
        Avatar(
            avatarData = AvatarData(id = state.avatarId, name = state.title.ifEmpty { null }, url = state.avatarUrl, size = AvatarSize.IncomingCall),
            avatarType = AvatarType.User,
            modifier = modifier,
            forcedAvatarSize = size,
            showsAgentBadge = showsAgentBadge,
        )
    }
}

@Composable
private fun Stage(state: CallScreenState, elapsedRealtime: () -> Long, modifier: Modifier = Modifier) {
    if (windowHeight() < LOW_WINDOW) return LowStage(state, elapsedRealtime, modifier)
    // Scrolls when a long name at large type is taller than the stage, rather than run under the controls
    Column(
        // The scroll clips what it holds: the Aura's room above the face, and as much below, so that the face stands where it would without
        modifier = modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = AURA_ROOM - FACE_PLACE),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PeerFace(state)
        Spacer(Modifier.height(24.dp))
        StatusBlock(state, elapsedRealtime, Modifier.fillMaxWidth())
    }
}

/** The other side's face, its voice round it (iOS `NativeCallStageAvatar`); before they are here, the face alone in the same place. */
@Composable
private fun PeerFace(state: CallScreenState, size: Dp = AvatarSize.IncomingCall.dp) {
    Box(Modifier.testTag(CALL_FACE)) {
        FaceInAura(state.peer?.userId, Modifier.padding(FACE_PLACE)) { CallAvatar(state, size = size) }
        // Over the ring, not under it
        state.heardIn?.let { HeardInBadge(it, Modifier.align(Alignment.BottomEnd)) }
    }
}

/**
 * A phone on its side (as the assistant's page there): the face and the words beside each other, so that how long the call goes and that it
 * is over are seen without scrolling. The name gives way before that line does, cut after two lines and smaller at a large text size; the
 * line and what it says under it have their place always, so nothing moves as they change. A window that is narrow too (split screen), or
 * lower than the face, has the words alone: by its size, never by what they say.
 */
@Composable
private fun LowStage(state: CallScreenState, elapsedRealtime: () -> Long, modifier: Modifier = Modifier) {
    val isTextLarge = windowHeight() / LocalDensity.current.fontScale < LEAST_FOR_LARGE_NAME
    val isWide = screenWidth() >= BESIDE_FACE_DP + BESIDE_FACE_WORDS_DP * LocalDensity.current.fontScale
    BoxWithConstraints(modifier = modifier.padding(horizontal = 24.dp).widthIn(max = 560.dp)) {
        val hasFace = isWide && maxHeight >= SMALL_FACE + FACE_PLACE * 2
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (hasFace) PeerFace(state, SMALL_FACE)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                CallName(
                    state = state,
                    style = if (isTextLarge) ElementTheme.typography.fontHeadingSmMedium else ElementTheme.typography.fontHeadingLgBold,
                    maxLines = 2,
                    // Its badge goes with the face; the button in the head shows the language
                    heardIn = state.heardIn.takeUnless { hasFace },
                )
                Spacer(Modifier.height(8.dp))
                KeptPlace {
                    CallLine(state, elapsedRealtime, Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite })
                    detailLine(state)?.let { CallDetail(it, Modifier.padding(top = 6.dp)) }
                }
            }
        }
    }
}

/** The name, then «🔒 status · 4:12 ▂▄▆», then the detail line. A blank name keeps its height while the call is set up. */
@Composable
private fun StatusBlock(state: CallScreenState, elapsedRealtime: () -> Long, modifier: Modifier = Modifier, compact: Boolean = false) {
    Column(modifier = modifier.padding(horizontal = if (compact) 4.dp else 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CallName(state, if (compact) ElementTheme.typography.fontHeadingSmMedium else ElementTheme.typography.fontHeadingLgBold)
        Spacer(Modifier.height(if (compact) 2.dp else 8.dp))
        CallLine(state, elapsedRealtime, Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite })
        detailLine(state)?.let { detail ->
            Spacer(Modifier.height(6.dp))
            CallDetail(detail)
        }
    }
}

/** The screen's heading: the other side's name, whole at any size where it can be; while the call is set up, the status says it. */
@Composable
private fun CallName(state: CallScreenState, style: TextStyle, maxLines: Int = Int.MAX_VALUE, heardIn: LanguageLabel? = null) {
    val starting = statusText(state.status)
    val heard = heardIn?.let { heardInText(it) }
    Text(
        text = state.title.ifEmpty { " " },
        // A long name breaks between words, a word too long for the line with a hyphen
        style = style.copy(lineBreak = LineBreak.Heading, hyphens = Hyphens.Auto),
        color = callColors().ink,
        textAlign = TextAlign.Center,
        maxLines = maxLines,
        overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
        modifier = Modifier.semantics {
            heading()
            when {
                state.title.isEmpty() -> contentDescription = starting
                heard != null -> contentDescription = "${state.title}, $heard"
            }
        },
    )
}

@Composable
private fun CallDetail(detail: String, modifier: Modifier = Modifier) = Text(
    text = detail,
    style = ElementTheme.typography.fontBodyMdRegular,
    color = callColors().secondaryInk,
    textAlign = TextAlign.Center,
    modifier = modifier,
)

/** «🔒 status · 4:12 ▂▄▆». */
@Composable
internal fun CallLine(state: CallScreenState, elapsedRealtime: () -> Long, modifier: Modifier = Modifier) {
    val ink = callColors().secondaryInk
    LineAndTail(
        line = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (state.isEncrypted) Icon(CompoundIcons.LockSolid(), contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
                Text(
                    text = statusLine(state, elapsedRealtime),
                    style = ElementTheme.typography.fontBodyLgRegular,
                    color = ink,
                    textAlign = TextAlign.Center,
                )
            }
        },
        tail = { state.signalBars?.let { SignalBars(it, ink) } },
        gap = 6.dp,
        modifier = modifier,
    )
}

/**
 * The status (W7 § 2) and, from the first `connected`, the timer; after the end its length, standing still. With one's assistant there is
 * nobody to count: the timer is alone, and the assistant's page says what it does.
 */
@Composable
private fun statusLine(state: CallScreenState, elapsedRealtime: () -> Long): String {
    val status = if (state.assistants.stage != null && state.status is CallStatus.Present) "" else statusText(state.status)
    val ended = state.status as? CallStatus.Ended
    val start = state.connectedAtMs
    val separator = stringResource(SpiralStrings.common_call_length_separator)
    if (ended != null) return listOfNotNull(status, ended.durationMs?.let(::formatCallDuration)).joinToString(separator)
    if (start == null) return status
    val duration = formatCallDuration(tickingNow(start, elapsedRealtime) - start)
    return if (status.isEmpty()) duration else status + separator + duration
}

/** Counts and the timer sit beside the separator: the language's (iOS's string), «، » where a dot would join Arabic-script digits. */
@Composable
internal fun statusText(status: CallStatus): String = when (status) {
    is CallStatus.Connecting -> stringResource(SpiralStrings.screen_native_call_status_connecting)
    CallStatus.Ringing -> stringResource(SpiralStrings.screen_native_call_status_ringing)
    is CallStatus.Waiting -> listOfNotNull(
        stringResource(SpiralStrings.screen_native_call_status_waiting),
        status.agents.takeIf { it > 0 }?.let { pluralStringResource(SpiralPlurals.screen_native_call_status_agent_count, it, it) },
    ).joinToString(stringResource(SpiralStrings.common_call_length_separator))
    is CallStatus.Present -> listOfNotNull(
        status.people.takeIf { it > 0 }?.let { pluralStringResource(SpiralPlurals.screen_native_call_status_people_count, it, it) },
        status.agents.takeIf { it > 0 }?.let { pluralStringResource(SpiralPlurals.screen_native_call_status_agent_count, it, it) },
    ).joinToString(stringResource(SpiralStrings.common_call_length_separator))
    CallStatus.OnHold -> stringResource(SpiralStrings.screen_native_call_status_on_hold)
    CallStatus.Reconnecting -> stringResource(SpiralStrings.screen_native_call_status_reconnecting)
    is CallStatus.Ended -> stringResource(
        when (status.end) {
            CallEnd.Declined -> SpiralStrings.screen_native_call_status_declined
            CallEnd.Unanswered -> SpiralStrings.screen_native_call_status_no_answer
            CallEnd.EveryoneLeft -> SpiralStrings.screen_native_call_status_everyone_left
            CallEnd.ConnectionLost -> SpiralStrings.screen_native_call_status_connection_lost
            CallEnd.UserHungUp, CallEnd.RemoteEnded, is CallEnd.Failed -> SpiralStrings.screen_native_call_status_ended
        }
    )
}

@Composable
internal fun detailLine(state: CallScreenState): String? {
    val status = when (val status = state.status) {
        is CallStatus.Connecting -> if (status.isEncrypted) stringResource(SpiralStrings.screen_native_call_status_connecting_detail) else null
        CallStatus.OnHold -> stringResource(SpiralStrings.screen_native_call_status_on_hold_detail)
        CallStatus.Reconnecting -> stringResource(SpiralStrings.screen_native_call_status_reconnecting_detail)
        else -> null
    }
    // A peer who isn't there is otherwise only silence (iOS's face says it under the name). Not their first second, which would only flash
    val peer = state.peerNote?.takeIf { it != SeatNote.CONNECTING }?.let { noteText(it) }
    // The camera stopped in the background is said too, never instead of a hold or a reconnect
    val camera = if (state.didStopCameraInBackground) stringResource(SpiralStrings.spiral_call_camera_stopped_in_background) else null
    return listOfNotNull(status, peer, camera).joinToString("\n").ifEmpty { null }
}

/**
 * The assistants' pill over the controls, where iOS has it (operator, 2026-12-22), while an assistant is in the call: its row opens and closes
 * smoothly, and the stage gives it the height. The controls stand at the foot in the screen's middle whatever the pill does: neither it nor its
 * words move them. A window on its side has no height to give, so the pill stands before the controls there, which leave it that room whether it
 * is there or not; the camera's flip is counted before it is there, so the pill keeps its line. A window too narrow for «Assistant» among the
 * controls has it over them, and the pill in its place.
 *
 * Over the controls the pill and [event] are as wide as they are with hang-up, edge to edge (operator, 2026-12-27): the width is measured from
 * the controls in the same pass, never from the words, so the camera's flip widens all of it in one frame. Two
 * lines of large text make the pill taller, up from its foot into the room over it, so that the stage doesn't move either.
 *
 * [event] grows out of the pill and takes its place, up from its foot: over the stage where it is taller, never over the controls, and both
 * stay where they are. Where the pill stands beside the controls, the event stands over them, between our own small picture's two sides: the
 * stage is too low there for the picture to rise over it.
 */
@Composable
private fun ControlsAndPill(state: CallScreenState, event: CapsuleState?, onReach: (Int) -> Unit, modifier: Modifier = Modifier) {
    val isLow = windowHeight() < LOW_WINDOW
    val isCovered = event != null && !isLow
    val strength by animateFloatAsState(if (isCovered) 0f else 1f, EventFade, label = "pill")
    val grown by animateFloatAsState(if (isCovered) EVENT_SCALE else 1f, EventSpring, label = "pill")
    val stageVoice = state.peer?.userId
    val pill = state.assistants.pill
    val isPlaceKept = state.assistants.isPillPlaceKept
    val buttonOver = assistantButton(state)?.takeIf { screenWidth() < ASSISTANT_IN_TIGHT_ROW_DP }?.let { it.copy(isEnabled = it.isEnabled && !isCovered) }
    // What it said last, while its row closes; under an event that covers it the row stays, so that nothing moves by the event's buttons (iOS)
    var last by remember { mutableStateOf(pill) }
    SideEffect { if (pill != null) last = pill }
    Layout(
        contents = listOf(
            {
                AnimatedVisibility(
                    visible = pill != null || isPlaceKept || buttonOver != null || isCovered && last != null,
                    enter = fadeIn() + expandVertically(expandFrom = Alignment.Top, clip = false),
                    exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top, clip = false),
                    label = "pill's row",
                ) {
                    // The assistant's page has the button there alone, and a long name over it: it keeps the row as low as it can be
                    val top = if (state.assistants.stage == null) PILL_ROW_GAP else 4.dp
                    val place = Modifier.padding(top = top, bottom = PILL_ROW_GAP).graphicsLayer {
                        alpha = strength
                        scaleX = grown
                        scaleY = grown
                    }
                    val shown = pill ?: last.takeUnless { isPlaceKept }
                    when {
                        pill == null && buttonOver != null -> AssistantButton(buttonOver, state, 48.dp, place)
                        shown == null -> Spacer(place.height(PILL_HEIGHT))
                        else -> AssistantsPill(
                            state = shown,
                            onClick = { state.eventSink(CallScreenEvent.Assistants(AssistantsEvent.OpenFromPill)) },
                            isAcross = !isLow,
                            stageVoice = stageVoice,
                            isCovered = isCovered || pill == null,
                            modifier = place.upFromFoot(PILL_HEIGHT),
                        )
                    }
                }
            },
            { Controls(state) },
            { CallCapsule(event, state.eventSink, stageVoice = stageVoice) },
        ),
        modifier = modifier,
    ) { (pills, controls, events), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val gap = PILL_ROW_GAP.roundToPx()
        val row = controls.first().measure(loose)
        val before = PILL_BESIDE_WIDTH.roundToPx() + gap
        val isBeside = isLow && loose.maxWidth - ALL_CONTROLS_WIDTH.roundToPx() >= before
        val x = ((loose.maxWidth - row.width) / 2).let { if (isBeside && assistantButton(state) != null) it.coerceAtLeast(before) else it }
        val across = if (isLow) loose else loose.copy(maxWidth = row.width)
        val pillRow = pills.firstOrNull()?.measure(if (isBeside) loose.copy(maxWidth = x - gap) else across)
        val over = if (pillRow == null || isBeside) 0 else pillRow.height
        val between = loose.maxWidth - 2 * TILE_SIDE.roundToPx()
        val isBetween = isLow && state.localVideo != null && between >= LEAST_IN_HEAD.roundToPx()
        val card = events.first().measure(if (isBetween) loose.copy(maxWidth = between) else across)
        val foot = if (over > 0 && !isLow) over - gap else -gap
        onReach(if (card.height > 0 && !isBetween) (card.height - foot).coerceAtLeast(0) else 0)
        layout(loose.maxWidth, over + row.height) {
            when {
                pillRow == null -> Unit
                isBeside -> pillRow.placeRelative(x - gap - pillRow.width, (row.height - pillRow.height) / 2)
                else -> pillRow.placeRelative((loose.maxWidth - pillRow.width) / 2, 0)
            }
            row.placeRelative(x, over)
            card.placeRelative((loose.maxWidth - card.width) / 2, foot - card.height)
        }
    }
}

/** What is taller than [height] stands up from its foot into the room over it: nothing round it moves. */
private fun Modifier.upFromFoot(height: Dp) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val kept = placeable.height.coerceAtMost(height.roundToPx())
    layout(placeable.width, kept) { placeable.place(0, kept - placeable.height) }
}

/** «Assistant» of this call; null where it has none. */
private fun assistantButton(state: CallScreenState): AssistantButtonState? {
    val stage = state.assistants.stage ?: return state.assistants.button
    return AssistantButtonState(isEnabled = stage.isButtonEnabled, isInCall = stage.isInCall).takeIf { stage.hasButton }
}

/**
 * «Assistant» comes first among the controls, as on iOS, from the first frame to the end: it opens the sheet. Only the width decides, the
 * camera's flip counted before it is there, so the button never changes its place; [ControlsAndPill] has it where they are too narrow for it.
 */
@Composable
private fun Controls(state: CallScreenState, modifier: Modifier = Modifier) {
    val assistant = assistantButton(state)
    val width = screenWidth()
    if (assistant == null || width < ASSISTANT_IN_TIGHT_ROW_DP) {
        ControlsRow(state, if (width >= FOUR_IN_ROW_DP) ControlsSize.Regular else ControlsSize.Tight, modifier)
    } else {
        ControlsRow(state, if (width >= ASSISTANT_IN_ROW_DP) ControlsSize.Regular else ControlsSize.Tight, modifier) { AssistantButton(assistant, state, it) }
    }
}

/** [inset]: how far a control's circle stands inside its place, which takes the taps: two that are on beside each other stay two. */
private enum class ControlsSize(val button: Dp, val gap: Dp, val edge: Dp, val inset: Dp) {
    Regular(button = 52.dp, gap = 4.dp, edge = 8.dp, inset = 0.dp),
    Tight(button = 48.dp, gap = 0.dp, edge = 4.dp, inset = 2.dp),
}

/** Opens the assistants' sheet; filled while the assistant is in the call. */
@Composable
private fun AssistantButton(assistant: AssistantButtonState, state: CallScreenState, size: Dp, modifier: Modifier = Modifier) {
    val colors = callColors()
    // On its page there is one assistant, and it is said as it is drawn (iOS)
    val label = if (state.assistants.stage == null) SpiralStrings.screen_native_call_agent_center_open else SpiralStrings.screen_native_call_control_agent
    FilledIconButton(
        onClick = { state.eventSink(CallScreenEvent.Assistants(AssistantsEvent.Open)) },
        enabled = assistant.isEnabled && !state.isOver,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = if (assistant.isInCall) ElementTheme.colors.bgAccentRest else colors.control,
            contentColor = if (assistant.isInCall) colors.onSolid else colors.controlIcon,
            disabledContainerColor = colors.control,
            disabledContentColor = colors.controlIcon.copy(alpha = WAITING),
        ),
        modifier = modifier.size(size),
    ) {
        Icon(painterResource(SpiralIcons.peekLayers), contentDescription = stringResource(label))
    }
}

/** The tab bar's shape (AD32): a pill of toggles, the red hang-up beside it. */
@Composable
private fun ControlsRow(state: CallScreenState, size: ControlsSize, modifier: Modifier = Modifier, first: (@Composable (Dp) -> Unit)? = null) {
    val colors = callColors()
    val enabled = !state.isOver
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .background(colors.control, RoundedCornerShape(percent = 50)) // raw: iOS's call shapes
                .padding(horizontal = size.edge, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(size.gap),
        ) {
            first?.invoke(size.button)
            // Each a switch named by its label, as iOS's labels: TalkBack says its state, never the action as the state
            ControlToggle(
                checked = state.isMuted || state.isMicrophoneBlocked,
                icon = if (state.isMuted || state.isMicrophoneBlocked) CompoundIcons.MicOffSolid() else CompoundIcons.MicOnSolid(),
                label = stringResource(SpiralStrings.screen_native_call_control_mute),
                // Android records silence for us: the microphone isn't muted, it's blocked, and TalkBack says so (W7 § 10.2)
                state = if (state.isMicrophoneBlocked) stringResource(SpiralStrings.spiral_call_microphone_blocked) else null,
                enabled = enabled,
                size = size,
                onClick = { state.eventSink(CallScreenEvent.ToggleMicrophone) },
            )
            ControlToggle(
                checked = state.isCameraOn,
                icon = if (state.isCameraOn) CompoundIcons.VideoCallSolid() else CompoundIcons.VideoCallOffSolid(),
                label = stringResource(SpiralStrings.screen_native_call_control_video),
                enabled = enabled,
                size = size,
                onClick = { state.eventSink(CallScreenEvent.ToggleCamera) },
            )
            if (state.audioRoutes.hasExternal) {
                // With a headset or a car the sound button opens the picker: a button, not a switch
                ControlButton(
                    icon = if (state.audioRoutes.selected is AudioRoute.External) CompoundIcons.HeadphonesSolid() else CompoundIcons.VolumeOnSolid(),
                    label = stringResource(SpiralStrings.a11y_native_call_audio_routes),
                    enabled = enabled,
                    size = size,
                    onClick = { state.eventSink(CallScreenEvent.ToggleSpeaker) },
                )
            } else {
                ControlToggle(
                    checked = state.isSpeakerOn,
                    icon = CompoundIcons.VolumeOnSolid(),
                    label = stringResource(SpiralStrings.screen_native_call_control_sound),
                    enabled = enabled,
                    size = size,
                    onClick = { state.eventSink(CallScreenEvent.ToggleSpeaker) },
                )
            }
            if (state.isCameraOn) {
                ControlButton(
                    icon = CompoundIcons.SwitchCameraSolid(),
                    label = stringResource(SpiralStrings.a11y_native_call_switch_camera),
                    enabled = enabled,
                    size = size,
                    onClick = { state.eventSink(CallScreenEvent.SwitchCamera) },
                )
            }
        }
        FilledIconButton(
            onClick = { state.eventSink(CallScreenEvent.HangUp) },
            enabled = enabled,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.hangUp, contentColor = colors.onSolid),
            modifier = Modifier.size(64.dp),
        ) {
            Icon(imageVector = CompoundIcons.EndCall(), contentDescription = stringResource(SpiralStrings.a11y_native_call_end))
        }
    }
}

/** [inset] inside its place, all of which takes the taps. */
private fun Modifier.circle(color: Color, inset: Dp) =
    if (inset == 0.dp) background(color) else drawBehind { drawCircle(color, size.minDimension / 2 - inset.toPx()) }

@Composable
private fun ControlToggle(
    checked: Boolean,
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    size: ControlsSize,
    onClick: () -> Unit,
    state: String? = null,
) {
    val colors = callColors()
    IconToggleButton(
        checked = checked,
        onCheckedChange = { onClick() },
        enabled = enabled,
        modifier = Modifier
            .size(size.button)
            .clip(CircleShape)
            .background(colors.control)
            .then(if (checked) Modifier.circle(colors.controlOn, size.inset) else Modifier)
            .semantics {
                contentDescription = label
                role = Role.Switch
                if (state != null) stateDescription = state
            },
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = if (checked) colors.controlIconOn else colors.controlIcon)
    }
}

@Composable
private fun ControlButton(icon: ImageVector, label: String, enabled: Boolean, size: ControlsSize, onClick: () -> Unit) {
    val colors = callColors()
    FilledIconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.control, contentColor = colors.controlIcon),
        modifier = Modifier.size(size.button),
    ) {
        Icon(imageVector = icon, contentDescription = label)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoutePicker(state: CallScreenState) {
    ModalBottomSheet(onDismissRequest = { state.eventSink(CallScreenEvent.DismissRoutes) }, scrollable = false) {
        Text(
            text = stringResource(SpiralStrings.screen_native_call_audio_routes_title),
            style = ElementTheme.typography.fontHeadingSmMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
        )
        state.audioRoutes.available.forEach { route ->
            val selected = route == state.audioRoutes.selected
            ListItem(
                leadingContent = ListItemContent.Icon(IconSource.Vector(routeIcon(route))),
                trailingContent = if (selected) ListItemContent.Icon(IconSource.Vector(CompoundIcons.Check())) else null,
                onClick = { state.eventSink(CallScreenEvent.SelectRoute(route)) },
                modifier = Modifier.semantics {
                    role = Role.RadioButton
                    this.selected = selected
                },
            ) {
                Text(routeName(route))
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun routeName(route: AudioRoute): String = when (route) {
    // The phone's own earpiece: Android has no «iPhone»; the name is the operator's to decide (W7 Q6)
    AudioRoute.Earpiece -> stringResource(SpiralStrings.screen_native_call_audio_route_iphone)
    AudioRoute.Speaker -> stringResource(SpiralStrings.screen_native_call_audio_route_speaker)
    is AudioRoute.External -> route.name
}

@Composable
private fun routeIcon(route: AudioRoute): ImageVector = when (route) {
    AudioRoute.Earpiece -> CompoundIcons.Earpiece()
    AudioRoute.Speaker -> CompoundIcons.VolumeOnSolid()
    is AudioRoute.External -> CompoundIcons.HeadphonesSolid()
}

@Composable
private fun CallAlertDialog(
    alert: CallAlert,
    isCallAnywayBusy: Boolean,
    eventSink: (CallScreenEvent) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDevices: () -> Unit,
) {
    val dismiss = { eventSink(CallScreenEvent.DismissAlert) }
    when (alert) {
        is CallAlert.Failed -> ErrorDialog(
            title = stringResource(SpiralStrings.screen_native_call_error_title),
            content = stringResource(alert.failure.text()),
            onSubmit = dismiss,
        )
        // The words both apps share (docs/DESIGNS/call-ring-refused-copy-1.0.5.md): over one's own device nobody is called, since one tap
        // would accept an unknown login for good. Its button only leads to the devices
        is CallAlert.RingRefused -> when (alert.reason) {
            CallAlert.RingRefused.Reason.OWN_DEVICE -> ConfirmationDialog(
                title = stringResource(SpiralStrings.screen_native_call_error_title),
                content = stringResource(alert.reason.text()),
                submitText = stringResource(SpiralStrings.screen_settings_devices_title),
                cancelText = stringResource(CommonStrings.action_close),
                onSubmitClick = onOpenDevices,
                onDismiss = dismiss,
            )
            CallAlert.RingRefused.Reason.IDENTITY_RESET -> ConfirmationDialog(
                title = stringResource(SpiralStrings.screen_native_call_error_title),
                content = stringResource(alert.reason.text(), alert.name),
                submitText = callAnywayText(SpiralStrings.screen_native_call_ring_refused_withdraw_and_call, isCallAnywayBusy),
                cancelText = stringResource(CommonStrings.action_close),
                onSubmitClick = { eventSink(CallScreenEvent.CallAnyway) },
                onDismiss = dismiss,
            )
            CallAlert.RingRefused.Reason.THEIR_DEVICE -> ConfirmationDialog(
                title = stringResource(SpiralStrings.screen_native_call_error_title),
                content = stringResource(alert.reason.text(), alert.name),
                submitText = callAnywayText(SpiralStrings.screen_native_call_ring_refused_call_anyway, isCallAnywayBusy),
                cancelText = stringResource(CommonStrings.action_close),
                onSubmitClick = { eventSink(CallScreenEvent.CallAnyway) },
                onDismiss = dismiss,
            )
        }
        CallAlert.CameraFailed -> ErrorDialog(
            title = stringResource(SpiralStrings.screen_native_call_camera_failed_title),
            content = stringResource(SpiralStrings.screen_native_call_camera_failed_message),
            onSubmit = dismiss,
        )
        CallAlert.CameraDenied -> ConfirmationDialog(
            title = stringResource(SpiralStrings.screen_native_call_camera_denied_title),
            content = stringResource(SpiralStrings.screen_native_call_camera_denied_message),
            submitText = stringResource(SpiralStrings.screen_native_call_camera_denied_settings),
            onSubmitClick = {
                dismiss()
                onOpenSettings()
            },
            onDismiss = dismiss,
        )
        CallAlert.MicrophoneDenied -> ConfirmationDialog(
            title = stringResource(SpiralStrings.spiral_call_microphone_denied_title),
            content = stringResource(SpiralStrings.spiral_call_microphone_denied_message),
            submitText = stringResource(SpiralStrings.screen_native_call_camera_denied_settings),
            onSubmitClick = {
                dismiss()
                onOpenSettings()
            },
            onDismiss = dismiss,
        )
        CallAlert.PhoneCallActive -> ErrorDialog(
            title = stringResource(SpiralStrings.screen_native_call_error_title),
            content = stringResource(SpiralStrings.spiral_call_phone_call_active),
            submitText = stringResource(CommonStrings.action_ok),
            onSubmit = dismiss,
        )
    }
}

/**
 * «Call anyway», or «Please wait…» while the screen acts on its tap (D9): Element's dialog has no busy button, and a tap meanwhile is
 * remembered, not lost.
 */
@Composable
private fun callAnywayText(label: Int, isBusy: Boolean): String = stringResource(if (isBusy) CommonStrings.common_please_wait else label)

fun CallFailure.text(): Int = when (this) {
    CallFailure.COULD_NOT_JOIN -> SpiralStrings.screen_native_call_failure_join
    CallFailure.COULD_NOT_CONNECT_TO_CALL -> SpiralStrings.screen_native_call_failure_join_connection
    CallFailure.COULD_NOT_CONNECT_TO_JOIN -> SpiralStrings.screen_native_call_failure_joining_connection
    // Said with the person and the button (CallAlert.RingRefused); alone only if nobody can be named, in the keys' words
    CallFailure.RING_REFUSED,
    CallFailure.RING_KEYS_NOT_SHARED -> SpiralStrings.screen_native_call_ring_refused_keys
    CallFailure.SERVER_UNREACHABLE -> SpiralStrings.screen_native_call_failure_server
    CallFailure.COULD_NOT_CONNECT -> SpiralStrings.screen_native_call_failure_connect
    CallFailure.DISCONNECTED -> SpiralStrings.screen_native_call_failure_disconnected
}

/** How wide the window is for its text, in dp: at 200 % a phone holds half of what it does. */
@Composable
internal fun textWidth(): Float = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp().value / fontScale }

/** The window's width in dp, whatever the text size. */
@Composable
private fun screenWidth(): Float = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp().value }

/** A picture that is only drawn anew, as the window opens, is there sooner: the card doesn't flash before it. */
private const val PICTURE_COMES_MS = 250L

/** The window that holds the microphone, camera, sound and flip with hang-up beside them, in dp: under it hang-up would give up its width. */
private const val FOUR_IN_ROW_DP = 344f

/** How much of a control shows while it waits for what it needs. */
private const val WAITING = 0.4f

/** The window that holds five controls and hang-up beside them, in dp; and the one that holds them at 48 dp each, side by side. */
private const val ASSISTANT_IN_ROW_DP = 400f
private const val ASSISTANT_IN_TIGHT_ROW_DP = 356f

/** The controls with hang-up at their widest, «Assistant» and the flip among them; and the least a pill beside them needs, its picture and a word. */
private val ALL_CONTROLS_WIDTH = 368.dp
private val PILL_BESIDE_WIDTH = 100.dp

/** The pill's own place; two lines of large text rise out of it, into the room over it. */
private val PILL_HEIGHT = 48.dp

/** Over the pill and under it. */
private val PILL_ROW_GAP = 12.dp

/** The window from which a video call's name stands in the head's row, in the screen's middle: as much on either side of it as REC's side takes. */
private const val NAME_IN_ROW_DP = 176f
private const val NAME_IN_ROW_WORDS_DP = 344f

/** The other side's face, for tests. */
@VisibleForTesting
internal const val CALL_FACE = "call-face"

/** The least a capsule or a ring's banner needs in the head's middle. */
private val LEAST_IN_HEAD = 280.dp

/** What is kept round a 1:1 face, and how far its Aura reaches at its loudest (at 120 dp; a smaller face's less). */
private val FACE_PLACE = 10.dp
private val AURA_ROOM = 30.dp

/** The window that holds [SMALL_FACE] beside the call's line in one row: its side and what the words need, in dp. */
private const val BESIDE_FACE_DP = 180f
private const val BESIDE_FACE_WORDS_DP = 230f

/** A low window's height for its text, from which the name has its size of an upright phone. */
private val LEAST_FOR_LARGE_NAME = 300.dp
