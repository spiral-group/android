/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.roundToIntRect
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralcall.core.SeatNote
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.ui.voice.CallTileEdge
import io.element.android.features.spiralcall.impl.ui.voice.FaceInAura
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlin.math.max

/*
 * A group call's two faces (W7 § 9; iOS `groupVideoFocus` and `NativeCallPeopleSpotlight`, the operator's picks of question
 * 383): with a camera or a screen on, Focus, the staged person's picture large and everyone else's in a strip under it (beside
 * it in landscape); without, Spotlight, the staged person's face large and the others' in a strip at the foot. The strip shows
 * whole tiles only, in pages, as many as fit at their smallest; dots mark the pages. Agents are never among them.
 */

private val TILE_SPACING = 8.dp
private val STAGE_CORNER = 24.dp // raw: iOS's call shapes
private val TILE_CORNER = 16.dp // raw: iOS's call shapes

// iOS's 80 pt gives four tiles on its usual phone; 76 dp keeps four on a 360 dp Android phone
private val MIN_PICTURE_TILE = 76.dp
private val MIN_FACE_TILE = 76.dp

/** The gap between two pages, so that nothing of the next one stands in it. */
private val VOICE_ROOM = TILE_SPACING
private val STAGE_FACE = 120.dp
private val STRIP_FACE = 64.dp

/** How many whole tiles a page of [length] holds at no less than [minimum] each (at least one); 0 before it is measured. */
internal fun tilesPerPage(length: Float, minimum: Float, spacing: Float): Int {
    if (length <= 0f || minimum <= 0f) return 0
    return max(1, ((length + spacing) / (minimum + spacing)).toInt())
}

/** The tiles' smallest length grows with the text, so larger text fits fewer (iOS's `@ScaledMetric`). */
@Composable
private fun scaled(length: Dp): Dp = length * LocalDensity.current.fontScale.coerceAtMost(2f)

/** Focus: the stage's picture large, the strip of the others' under it, beside it when the screen is wider than tall. */
@Composable
internal fun GroupFocusStage(
    group: GroupCallState,
    /** Our own picture is mirrored: the front camera's, not the back's. */
    isOwnPictureMirrored: Boolean,
    modifier: Modifier = Modifier,
    onStageBounds: (android.graphics.Rect) -> Unit = {},
    video: @Composable (VideoSource, VideoLook, Modifier) -> Unit,
) {
    BoxWithConstraints(modifier = modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        val isWide = maxWidth > maxHeight
        val stage = @Composable { stageModifier: Modifier ->
            AnimatedContent(
                targetState = group.stage,
                contentKey = { it?.userId },
                transitionSpec = { stageFade() },
                label = "stage",
                modifier = stageModifier.onGloballyPositioned { coordinates ->
                    val bounds = coordinates.boundsInWindow().roundToIntRect()
                    onStageBounds(android.graphics.Rect(bounds.left, bounds.top, bounds.right, bounds.bottom))
                },
            ) { seat ->
                if (seat !=
                    null) {
                        PictureSeat(seat, STAGE_CORNER, AvatarSize.IncomingCall.dp, isCompact = false, isOwnPictureMirrored, Modifier.fillMaxSize(), video)
                    }
            }
        }
        if (isWide) {
            Row(horizontalArrangement = Arrangement.spacedBy(TILE_SPACING)) {
                stage(Modifier.weight(1f).fillMaxHeight())
                if (group.strip.isNotEmpty()) {
                    SeatStrip(group.strip, scaled(MIN_PICTURE_TILE * 3 / 4), isVertical = true, Modifier.fillMaxHeight()) { seat, length ->
                        PictureSeat(
                            seat,
                            TILE_CORNER,
                            40.dp,
                            isCompact = true,
                            isOwnPictureMirrored,
                            Modifier.size(width = length * 4 / 3, height = length),
                            video
                        )
                    }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(TILE_SPACING)) {
                stage(Modifier.weight(1f).fillMaxWidth())
                if (group.strip.isNotEmpty()) {
                    SeatStrip(group.strip, scaled(MIN_PICTURE_TILE), isVertical = false, Modifier.fillMaxWidth()) { seat, length ->
                        PictureSeat(
                            seat,
                            TILE_CORNER,
                            40.dp,
                            isCompact = true,
                            isOwnPictureMirrored,
                            Modifier.size(width = length, height = length * 4 / 3),
                            video
                        )
                    }
                }
            }
        }
    }
}

/**
 * Spotlight: the room's name and the call's status, the staged face large in the middle, the strip of the others' at the foot. [overStage]
 * stands over the faces, under the name.
 */
@Composable
internal fun GroupSpotlight(
    group: GroupCallState,
    modifier: Modifier = Modifier,
    overStage: @Composable BoxScope.() -> Unit = {},
    header: @Composable () -> Unit,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        header()
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Faces(group, Modifier.fillMaxSize())
            overStage()
        }
    }
}

@Composable
private fun Faces(group: GroupCallState, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            // A long name at large type scrolls rather than run under the strip
            Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                AnimatedContent(
                    targetState = group.stage,
                    contentKey = { it?.userId },
                    transitionSpec = { stageFade() },
                    label = "stage",
                ) { seat ->
                    // The scroll clips what it holds, and the fade while it runs: the Aura has its room in both
                    if (seat != null) FaceSeat(seat, STAGE_FACE, isLarge = true, Modifier.padding(horizontal = 24.dp, vertical = 20.dp))
                }
            }
        }
        if (group.strip.isNotEmpty()) {
            SeatStrip(
                group.strip,
                scaled(MIN_FACE_TILE),
                isVertical = false,
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)
            ) { seat, length ->
                FaceSeat(seat, minOf(STRIP_FACE, length - 24.dp), isLarge = false, Modifier.width(length))
            }
        }
    }
}

/**
 * The strip (iOS `NativeCallTileStrip`): pages of whole tiles, each page the strip's own length, the tiles stretched to fill
 * it; a swipe moves a page. Lazy: a page out of sight draws no picture.
 */
@Suppress("ContentSlotReused") // One strip, sideways or downwards: the two branches never draw at once
@Composable
private fun SeatStrip(
    seats: ImmutableList<SeatState>,
    minimum: Dp,
    isVertical: Boolean,
    modifier: Modifier = Modifier,
    tile: @Composable (SeatState, length: Dp) -> Unit,
) {
    BoxWithConstraints(modifier = modifier) {
        val length = if (isVertical) maxHeight else maxWidth
        val perPage = tilesPerPage(length.value, minimum.value, TILE_SPACING.value)
        if (perPage == 0) return@BoxWithConstraints
        val tileLength = (length - TILE_SPACING * (perPage - 1)) / perPage
        val pages = seats.chunked(perPage)
        val pager = rememberPagerState { pages.size }
        val arrangement = if (pages.size == 1) Arrangement.spacedBy(TILE_SPACING, Alignment.CenterHorizontally) else Arrangement.spacedBy(TILE_SPACING)
        if (isVertical) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                VerticalPager(
                    state = pager,
                    contentPadding = PaddingValues(vertical = VOICE_ROOM),
                    pageSpacing = TILE_SPACING,
                    modifier = Modifier.weight(1f, fill = false).withVoiceRoom(isVertical = true),
                    key = { it },
                ) { index ->
                    Column(
                        verticalArrangement = if (pages.size ==
                            1) {
                                Arrangement.spacedBy(TILE_SPACING, Alignment.CenterVertically)
                            } else {
                                Arrangement.spacedBy(TILE_SPACING)
                            },
                        modifier = Modifier.height(length),
                    ) {
                        pages[index].forEach { tile(it, tileLength) }
                    }
                }
                if (pages.size > 1) PageDots(pager, isVertical = true)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                HorizontalPager(
                    state = pager,
                    contentPadding = PaddingValues(horizontal = VOICE_ROOM),
                    pageSpacing = TILE_SPACING,
                    modifier = Modifier.withVoiceRoom(isVertical = false),
                    key = { it },
                ) { index ->
                    Row(horizontalArrangement = arrangement, verticalAlignment = Alignment.Top, modifier = Modifier.width(length)) {
                        pages[index].forEach { tile(it, tileLength) }
                    }
                }
                if (pages.size > 1) PageDots(pager, isVertical = false)
            }
        }
    }
}

/** A pager clips its two ends, where the first and the last tile's voice is drawn past them: longer by [VOICE_ROOM] at each, in the same place. */
private fun Modifier.withVoiceRoom(isVertical: Boolean): Modifier = layout { measurable, constraints ->
    val room = VOICE_ROOM.roundToPx()
    val wide = if (isVertical) constraints.offset(vertical = 2 * room) else constraints.offset(horizontal = 2 * room)
    val placeable = measurable.measure(wide)
    val x = if (isVertical) 0 else room
    val y = if (isVertical) room else 0
    layout(placeable.width - 2 * x, placeable.height - 2 * y) { placeable.place(-x, -y) }
}

/** One dot a page, the current one stronger. Only a mark: a swipe turns the page, and TalkBack swipes the strip itself. */
@Composable
private fun PageDots(pager: PagerState, isVertical: Boolean) {
    val ink = callColors().ink
    val dots = @Composable {
        repeat(pager.pageCount) { index ->
            Box(modifier = Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(6.dp).alpha(if (index == pager.currentPage) 0.75f else 0.25f).background(ink, CircleShape))
            }
        }
    }
    if (isVertical) Column(Modifier.clearAndSetSemantics {}) { dots() } else Row(Modifier.clearAndSetSemantics {}) { dots() }
}

/**
 * Over a picture the SFU paused to save the channel (iOS `NativeCallVideoTileView`, G10): the sound stays and the picture comes
 * back by itself; saying so is the difference between degradation and a silent freeze. Dimmed, the icon, and the words unless
 * [isCompact]. Who it is and that it is paused are said by the picture's own TalkBack node, not here.
 */
@Composable
internal fun PausedVeil(isCompact: Boolean, modifier: Modifier = Modifier) {
    val colors = callColors()
    Column(
        modifier = modifier.background(Color.Black.copy(alpha = 0.55f)), // raw: iOS's dimming over a paused picture
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(imageVector = CompoundIcons.VideoCallOff(), contentDescription = null, tint = colors.onSolid, modifier = Modifier.size(20.dp))
        if (!isCompact) {
            Text(
                stringResource(SpiralStrings.screen_native_call_video_paused),
                style = ElementTheme.typography.fontBodySmRegular,
                color = colors.onSolid
            )
        }
    }
}

/**
 * A person's picture (iOS `NativeCallVideoTileView`): their camera filling the frame or their screen fitting it, ours mirrored;
 * with no picture their avatar. Their name on a label at the foot, the muted mark before it; over it all the tile's edge, which their voice
 * bends, camera or not.
 */
@Composable
private fun PictureSeat(
    seat: SeatState,
    corner: Dp,
    avatarSize: Dp,
    isCompact: Boolean,
    isOwnPictureMirrored: Boolean,
    modifier: Modifier = Modifier,
    video: @Composable (VideoSource, VideoLook, Modifier) -> Unit,
) {
    val colors = callColors()
    val shape = RoundedCornerShape(corner)
    val name = seatName(seat)
    val note = seat.note?.let { noteText(it) }
    // Over a picture the label says what the picture can't: a hold, a reconnect, or media that can't be decrypted yet
    val caption = listOfNotNull(name, note.takeIf { seat.note != SeatNote.CONNECTING })
        .joinToString(stringResource(SpiralStrings.common_call_length_separator))
    val description = listOfNotNull(
        name,
        note,
        stringResource(SpiralStrings.screen_native_call_camera_off).takeIf { seat.video == null },
        stringResource(SpiralStrings.screen_native_call_video_paused).takeIf { seat.isStreamPaused },
        stringResource(SpiralStrings.a11y_native_call_participant_muted).takeIf { seat.isMuted },
        seat.heardIn?.let { heardInText(it) },
    ).joinToString(", ")
    val speaking = stringResource(SpiralStrings.a11y_native_call_participant_speaking)
    Box(modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                .background(colors.control)
                .clearAndSetSemantics {
                    contentDescription = description
                    if (seat.isSpeaking) stateDescription = speaking
                },
        ) {
            val picture = seat.video
            if (picture != null) {
                video(picture, VideoLook(mirror = seat.isLocal && isOwnPictureMirrored, inFrame = true), Modifier.fillMaxSize())
            } else {
                SeatAvatar(seat, avatarSize, Modifier.align(Alignment.Center))
            }
            if (seat.isStreamPaused) PausedVeil(isCompact = isCompact, modifier = Modifier.fillMaxSize())
            seat.heardIn?.let { HeardInBadge(it, Modifier.align(Alignment.TopStart).padding(if (isCompact) 4.dp else 12.dp), isCompact) }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(if (isCompact) 4.dp else 8.dp)
                    .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(percent = 50)) // raw: iOS's label over a picture
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (seat.isMuted) {
                    Icon(
                        imageVector = CompoundIcons.MicOffSolid(),
                        contentDescription = null,
                        tint = colors.onSolid,
                        modifier = Modifier.size(12.dp)
                    )
                }
                Text(
                    text = caption,
                    style = if (isCompact) ElementTheme.typography.fontBodyXsMedium else ElementTheme.typography.fontBodySmMedium,
                    color = colors.onSolid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        CallTileEdge(seat.userId, corner, Modifier.matchParentSize(), callVoiceColor())
    }
}

/** A person's face (iOS `NativeCallPersonFace`, `NativeCallStripFace`): their avatar in the Aura of their voice, their name and state under it. */
@Composable
private fun FaceSeat(seat: SeatState, size: Dp, isLarge: Boolean, modifier: Modifier = Modifier) {
    val colors = callColors()
    val name = seatName(seat)
    val note = seat.note?.let { noteText(it) }
    val speaking = stringResource(SpiralStrings.a11y_native_call_participant_speaking)
    val muted = stringResource(SpiralStrings.a11y_native_call_participant_muted)
    val heardIn = seat.heardIn?.let { heardInText(it) }
    Column(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = listOfNotNull(name, note, muted.takeIf { seat.isMuted }, heardIn).joinToString(", ")
            if (seat.isSpeaking) stateDescription = speaking
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            FaceInAura(seat.userId, Modifier.padding(if (isLarge) 10.dp else 5.dp)) { SeatAvatar(seat, size) }
            seat.heardIn?.let { HeardInBadge(it, Modifier.align(Alignment.BottomEnd).clearAndSetSemantics {}, isCompact = !isLarge) }
        }
        Row(
            modifier = Modifier
                .padding(top = if (isLarge) 16.dp else 8.dp)
                .widthIn(max = if (isLarge) Dp.Unspecified else size + 24.dp)
                .clearAndSetSemantics {}
                .background(colors.control, RoundedCornerShape(percent = 50)) // raw: iOS's call shapes
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (seat.isMuted) Icon(imageVector = CompoundIcons.MicOffSolid(), contentDescription = null, tint = colors.ink, modifier = Modifier.size(12.dp))
            Text(
                text = name,
                style = if (isLarge) ElementTheme.typography.fontBodyLgMedium else ElementTheme.typography.fontBodyXsMedium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (note != null) {
            Text(
                text = note,
                style = if (isLarge) ElementTheme.typography.fontBodyMdRegular else ElementTheme.typography.fontBodyXsRegular,
                color = colors.secondaryInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp).clearAndSetSemantics {},
            )
        }
    }
}

@Composable
private fun SeatAvatar(seat: SeatState, size: Dp, modifier: Modifier = Modifier) {
    Avatar(
        avatarData = AvatarData(id = seat.userId, name = seat.avatarName, url = seat.avatarUrl, size = AvatarSize.IncomingCall),
        avatarType = AvatarType.User,
        forcedAvatarSize = size,
        modifier = modifier,
    )
}

@Composable
private fun seatName(seat: SeatState): String = seat.name ?: stringResource(CommonStrings.common_you)

@Composable
internal fun noteText(note: SeatNote): String = stringResource(
    when (note) {
        SeatNote.CONNECTING -> SpiralStrings.screen_native_call_participant_connecting
        SeatNote.WAITING_FOR_KEYS -> SpiralStrings.screen_native_call_participant_waiting_for_keys
        SeatNote.ON_HOLD -> SpiralStrings.screen_native_call_status_on_hold
        SeatNote.RECONNECTING -> SpiralStrings.screen_native_call_participant_reconnecting
    }
)

private const val STAGE_FADE_MS = 300

/** As large as each is: a name's width changes, and nothing is clipped meanwhile. */
private fun AnimatedContentTransitionScope<*>.stageFade(): ContentTransform =
    fadeIn(tween(STAGE_FADE_MS)) togetherWith fadeOut(tween(STAGE_FADE_MS)) using SizeTransform(clip = false)

/** Whether a screen reader explores the screen by touch (TalkBack), followed as it is turned on and off. */
@Composable
internal fun rememberIsTouchExplorationOn(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    var isOn by remember(manager) { mutableStateOf(manager?.isTouchExplorationEnabled == true) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { isOn = it }
        manager?.addTouchExplorationStateChangeListener(listener)
        onDispose { manager?.removeTouchExplorationStateChangeListener(listener) }
    }
    return isOn
}
