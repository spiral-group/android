/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.Theme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.spiralCompoundColorsDark
import io.element.android.features.spiralcall.core.SeatNote
import io.element.android.features.spiralcall.impl.ui.voice.FaceInAura
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.spiral.AvatarField
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** Whose face the small window shows. */
@Immutable
private data class PipPerson(
    /** Null while the call is set up: nobody to draw yet. */
    val avatar: AvatarData?,
    /** Drawn as groups are everywhere, a rounded square. */
    val isGroup: Boolean,
    val name: String,
    /** Whose voice moves the Aura. */
    val voiceOf: String?,
    val isMuted: Boolean,
    /** What of theirs isn't there: their connection, a hold, their key. */
    val note: SeatNote?,
    /** The others of a group, without oneself. */
    val others: ImmutableList<SeatState>,
)

/**
 * The small window without a picture (operator, 2026-12-28, look A; iOS's is the same): the full call screen, smaller. The face in the Aura of
 * their voice, their name and how long the call goes, on their own colour or their blurred photo. In a group whoever is on the stage, the
 * others' small faces in the time's place; another speaker fades in over the last one, who stays in silence.
 *
 * Dark in the light theme too, face and ground, as a video call is. All sizes come from the window's, which the person can stretch. No count
 * of people, no lock, no controls: the window has its own.
 */
@Composable
internal fun PipCard(state: CallScreenState, elapsedRealtime: () -> Long, modifier: Modifier = Modifier) {
    val person = pipPerson(state)
    AlwaysDark {
        BoxWithConstraints(modifier.fillMaxSize().background(callColors().control)) {
            val width = maxWidth
            val height = maxHeight
            AnimatedContent(
                targetState = person,
                contentKey = { it.avatar?.id },
                // The new one comes over the last, which stays whole under it: the ground never shows through
                transitionSpec = { fadeIn(tween(SPEAKER_FADE_MS)) togetherWith ExitTransition.KeepUntilTransitionsFinished },
                label = "who the small window shows",
            ) { shown ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    AvatarField(shown.avatar, Modifier.matchParentSize())
                    PersonAndLine(shown, state, elapsedRealtime, width, height)
                }
            }
            if (state.isRecording) RecordingDot(Modifier.align(Alignment.TopStart).padding(DOT_PLACE))
        }
    }
}

@Composable
private fun AlwaysDark(content: @Composable () -> Unit) =
    ElementTheme(theme = Theme.Dark, applySystemBarsUpdate = false, compoundDark = spiralCompoundColorsDark) {
        CompositionLocalProvider(LocalCallColors provides CallColors.dark, content = content)
    }

@Composable
private fun PersonAndLine(person: PipPerson, state: CallScreenState, elapsedRealtime: () -> Long, width: Dp, height: Dp) {
    val isTextLarge = LocalDensity.current.fontScale >= LARGE_TEXT
    val isLow = height < width
    val face = minOf(
        width * if (isTextLarge) FACE_SHARE_LARGE_TEXT else FACE_SHARE,
        height * when {
            !isLow || !isTextLarge -> FACE_SHARE_OF_HEIGHT
            height < LOW_HEIGHT -> FACE_SHARE_LOWEST_LARGE_TEXT
            else -> FACE_SHARE_LOW_LARGE_TEXT
        },
    )
    // Of the height too: a window on its side has the width for larger ones, and no room under the name
    val smallFace = minOf(width * SMALL_FACE_SHARE, height * SMALL_FACE_SHARE_OF_HEIGHT)
    val words = lineWords(person, state)
    val isReconnecting = state.status == CallStatus.Reconnecting || person.note == SeatNote.RECONNECTING
    val isAway = isReconnecting || state.status == CallStatus.OnHold || person.note == SeatNote.ON_HOLD
    val hasFaces = words == null && person.others.isNotEmpty()
    // The name needs the room more than the clock does; what the call says of itself keeps its line
    val hasClock = words == null && !hasFaces && !isTextLarge
    val size = when {
        width < NARROW_WIDTH || height < LOW_HEIGHT || isLow && isTextLarge -> PipText.Small
        width >= STRETCHED_WIDTH && !isLow -> PipText.Large
        else -> PipText.Usual
    }
    val room = width - WORDS_EDGE * 2
    // Large text is made smaller before it is cut, but never under its usual size
    val smallest = if (isTextLarge) SMALLEST_LARGE_TEXT else SMALLEST_TEXT
    Column(modifier = Modifier.padding(horizontal = WORDS_EDGE), horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            FaceInAura(person.voiceOf.takeUnless { isReconnecting }) { Face(person, face, state, Modifier.alpha(if (isAway) AWAY_ALPHA else 1f)) }
            if (isReconnecting) ReconnectingArc(if (person.isGroup) maxOf(ARC_GAP_OF_GROUP, face * CORNER_SHARE) else ARC_GAP, Modifier.matchParentSize())
        }
        Spacer(Modifier.height(face * NAME_GAP_SHARE))
        val hasLine = hasFaces || words != null || hasClock
        // Only a high window holds two lines of the name and two of what the call says
        val isNoRoomForTwo = isLow || words != null && height < if (size == PipText.Large) HEIGHT_OF_FOUR_LARGE_LINES else HEIGHT_OF_FOUR_LINES
        val nameLines = if (isTextLarge && !isNoRoomForTwo) 2 else 1
        // On one line in spite of large text it may be as small as it usually gets, to be whole
        val smallestName = if (nameLines == 1) minOf(smallest, SMALLEST_TEXT / LocalDensity.current.fontScale) else smallest
        Text(
            text = person.name,
            style = fitted(person.name, size.ofName, room, nameLines, smallestName, whenCut = 1f),
            color = callColors().onSolid,
            textAlign = TextAlign.Center,
            maxLines = nameLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        if (hasLine) {
            // As high whatever stands in it: the face keeps its place
            Box(Modifier.padding(top = LINE_GAP).heightIn(min = smallFace + FACE_EDGE * 2), contentAlignment = Alignment.TopCenter) {
                when {
                    hasFaces -> Faces(person.others, smallFace, size)
                    words != null -> Words(words, size, room, maxLines = if (isLow) 1 else 2, smallest = smallest)
                    else -> Clock(clock(state, elapsedRealtime), person.isMuted, size)
                }
            }
        }
    }
}

/** The words' sizes, by the window's. */
private enum class PipText {
    Small,
    Usual,
    Large;

    val ofName: TextStyle
        @Composable get() = when (this) {
            Small -> ElementTheme.typography.fontBodyLgMedium
            Usual -> ElementTheme.typography.fontHeadingSmMedium
            Large -> ElementTheme.typography.fontHeadingLgRegular.copy(fontWeight = FontWeight.Medium)
        }
    val ofClock: TextStyle
        @Composable get() = when (this) {
            Small -> ElementTheme.typography.fontBodyMdRegular
            Usual -> ElementTheme.typography.fontBodyLgRegular
            Large -> ElementTheme.typography.fontHeadingSmRegular
        }
    val ofWords: TextStyle
        @Composable get() = when (this) {
            Small -> ElementTheme.typography.fontBodySmRegular
            Usual -> ElementTheme.typography.fontBodyMdRegular
            Large -> ElementTheme.typography.fontBodyLgRegular
        }
}

/**
 * [style], smaller where [text] doesn't fit in [room] and [lines], down to [smallest] of its size. Text that doesn't fit whole even so is cut
 * at [whenCut] of its size, or smaller where a word of it would break: a cut name isn't small as well. Text of a usual size keeps its line's
 * height, so nothing beside it moves.
 */
@Composable
private fun fitted(text: String, style: TextStyle, room: Dp, lines: Int, smallest: Float, whenCut: Float): TextStyle {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(text, style, room, lines, smallest, whenCut, density, measurer) {
        val widest = with(density) { room.roundToPx() }
        val words = if (lines == 1) emptyList() else text.split(' ')
        fun TextStyle.breaksNoWord() = words.all { measurer.measure(it, this, softWrap = false, maxLines = 1).size.width <= widest }
        fun TextStyle.holdsAll() = breaksNoWord() &&
            !measurer.measure(text, this, softWrap = lines > 1, maxLines = lines, constraints = Constraints(maxWidth = widest)).hasVisualOverflow
        fun sized(share: Float) = style.copy(
            fontSize = style.fontSize * share,
            lineHeight = if (density.fontScale >= LARGE_TEXT) style.lineHeight * share else style.lineHeight,
        )
        // Step by step: Android makes large text grow less than small, so a share of the size isn't the same share of the width
        val sizes = generateSequence(1f) { (it - SIZE_STEP).takeIf { next -> next >= smallest } }.map(::sized).toList()
        sizes.firstOrNull { it.holdsAll() }
            ?: if (whenCut == smallest) sizes.last() else sizes.firstOrNull { it.breaksNoWord() } ?: sizes.last()
    }
}

/** What the call says of itself; null while it simply goes, which the clock or the others' faces show. */
@Composable
private fun lineWords(person: PipPerson, state: CallScreenState): String? = when (val status = state.status) {
    is CallStatus.Present -> person.note?.let { noteText(it) }
    // Nobody is counted here
    is CallStatus.Waiting -> statusText(status.copy(agents = 0))
    else -> statusText(status)
}

@Composable
private fun clock(state: CallScreenState, elapsedRealtime: () -> Long): String {
    val start = state.connectedAtMs ?: return ""
    return formatCallDuration(tickingNow(start, elapsedRealtime) - start)
}

/** A state the call is in, said aloud when it comes. */
@Composable
private fun Words(text: String, size: PipText, room: Dp, maxLines: Int, smallest: Float) = Text(
    text = text,
    style = fitted(text, size.ofWords, room, maxLines, smallest, whenCut = smallest),
    color = callColors().onSolid,
    textAlign = TextAlign.Center,
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
)

@Composable
private fun Clock(text: String, isMuted: Boolean, size: PipText) {
    val ink = callColors().onSolid
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (isMuted) {
            Icon(
                imageVector = CompoundIcons.MicOff(),
                contentDescription = stringResource(SpiralStrings.a11y_native_call_participant_muted),
                tint = ink,
                modifier = Modifier.size(if (size == PipText.Large) 20.dp else 16.dp),
            )
        }
        Text(text = text, style = size.ofClock, color = ink, maxLines = 1)
    }
}

/** Up to three of the others, and how many more there are. */
@Composable
private fun Faces(others: ImmutableList<SeatState>, size: Dp, text: PipText) {
    val colors = callColors()
    val names = others.mapNotNull { it.name }.joinToString(", ")
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clearAndSetSemantics { contentDescription = names }) {
        Row(horizontalArrangement = Arrangement.spacedBy(-size * OVERLAP_SHARE)) {
            others.take(MOST_FACES).forEach { seat ->
                Avatar(
                    avatarData = AvatarData(id = seat.userId, name = seat.avatarName, url = seat.avatarUrl, size = AvatarSize.IncomingCall),
                    avatarType = AvatarType.User,
                    forcedAvatarSize = size,
                    modifier = Modifier.border(FACE_EDGE, colors.faceEdge, CircleShape).padding(FACE_EDGE),
                )
            }
        }
        val more = others.size - MOST_FACES
        if (more > 0) {
            Text(
                text = "+$more",
                // No larger than the faces need: a low window has no room for more
                style = if (text == PipText.Small) ElementTheme.typography.fontBodySmMedium else ElementTheme.typography.fontBodyMdMedium,
                color = colors.onSolid,
                maxLines = 1,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
    }
}

@Composable
private fun Face(person: PipPerson, size: Dp, state: CallScreenState, modifier: Modifier = Modifier) {
    val avatar = person.avatar
    if (avatar == null) {
        Spacer(modifier.size(size))
    } else {
        Avatar(
            avatarData = avatar,
            avatarType = if (person.isGroup) AvatarType.Room() else AvatarType.User,
            forcedAvatarSize = size,
            modifier = modifier,
            showsAgentBadge = state.assistants.stage == null,
        )
    }
}

/** Where the Aura stands at rest: a quarter of the circle goes round while the call looks for its way back. Without animations it stands. */
@Composable
private fun ReconnectingArc(gap: Dp, modifier: Modifier = Modifier) {
    val turn by rememberInfiniteTransition(label = "reconnecting").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(ARC_TURN_MS, easing = LinearEasing)),
        label = "reconnecting",
    )
    val color = callColors().onSolid
    Spacer(
        modifier.drawBehind {
            // Outside the face, where the Aura is too: neither takes room of its own
            val radius = size.minDimension / 2 + gap.toPx()
            val line = ARC_LINE.toPx()
            drawCircle(color, alpha = 0.25f, radius = radius, style = Stroke(line))
            drawArc(
                color = color,
                startAngle = turn - 90f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = center - Offset(radius, radius),
                size = Size(radius * 2, radius * 2),
                style = Stroke(line, cap = StrokeCap.Round),
            )
        }
    )
}

@Composable
private fun RecordingDot(modifier: Modifier = Modifier) {
    val recording = stringResource(SpiralStrings.a11y_native_call_recording)
    Box(modifier.size(DOT).background(RECORDING_RED, CircleShape).semantics { contentDescription = recording })
}

/** Who it is about: a group's staged person, else the call's own face. Never oneself: alone in a group, one sees the group. */
@Composable
private fun pipPerson(state: CallScreenState): PipPerson {
    val seat = state.group?.stage?.takeUnless { it.isLocal }
    if (seat != null) {
        return PipPerson(
            avatar = AvatarData(id = seat.userId, name = seat.avatarName, url = seat.avatarUrl, size = AvatarSize.IncomingCall),
            isGroup = false,
            name = seat.avatarName,
            voiceOf = seat.userId,
            isMuted = seat.isMuted,
            note = seat.note,
            others = state.group.strip.filter { !it.isLocal }.toImmutableList(),
        )
    }
    return PipPerson(
        avatar = state.avatarId.ifEmpty { null }
            ?.let { AvatarData(id = it, name = state.title.ifEmpty { null }, url = state.avatarUrl, size = AvatarSize.IncomingCall) },
        isGroup = state.group != null,
        name = state.title,
        voiceOf = state.peer?.userId,
        isMuted = state.isPeerMuted,
        note = state.peerNote,
        others = persistentListOf(),
    )
}

/** The face's part of the window, as drawn; smaller beside large text, and in a window that lies on its side. */
private const val FACE_SHARE = 0.56f
private const val FACE_SHARE_LARGE_TEXT = 0.49f
private const val FACE_SHARE_OF_HEIGHT = 0.34f
private const val FACE_SHARE_LOW_LARGE_TEXT = 0.22f
private const val FACE_SHARE_LOWEST_LARGE_TEXT = 0.16f
private const val NAME_GAP_SHARE = 0.24f
private const val SMALL_FACE_SHARE = 0.13f
private const val SMALL_FACE_SHARE_OF_HEIGHT = 0.14f
private const val OVERLAP_SHARE = 0.3f
private const val MOST_FACES = 3
private val FACE_EDGE = 1.5.dp
private const val LARGE_TEXT = 1.3f
private const val SMALLEST_TEXT = 0.74f
private const val SMALLEST_LARGE_TEXT = 0.49f
private const val SIZE_STEP = 0.05f
private val WORDS_EDGE = 8.dp
private val LINE_GAP = 4.dp

/** From here on the words are a size larger, and under the others a size smaller. */
private val STRETCHED_WIDTH = 240.dp
private val NARROW_WIDTH = 140.dp
private val LOW_HEIGHT = 120.dp
private val HEIGHT_OF_FOUR_LINES = 310.dp
private val HEIGHT_OF_FOUR_LARGE_LINES = 360.dp
private const val AWAY_ALPHA = 0.5f
private const val SPEAKER_FADE_MS = 300
private const val ARC_TURN_MS = 1_200
private val ARC_GAP = 8.dp

/** Past the corners of a group's rounded square. */
private val ARC_GAP_OF_GROUP = 14.dp
private const val CORNER_SHARE = 0.12f
private val ARC_LINE = 3.5.dp
private val DOT = 8.dp
private val DOT_PLACE = 16.dp
private val RECORDING_RED = Color(0xFFFF453A) // raw: the system's own recording red, which reads on every ground here
