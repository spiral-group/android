/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.MessagesMenuActions
import io.element.android.features.messages.impl.R
import io.element.android.features.messages.impl.SharedHistoryIcon
import io.element.android.features.messages.impl.topbars.MessagesViewTopBar
import io.element.android.features.roomcall.api.aStandByCallState
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.anAvatarData
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.text.toDp
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.matrix.ui.spiral.toWords
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.presence.PresenceText
import io.element.android.libraries.ui.strings.CommonPlurals
import kotlinx.collections.immutable.persistentListOf
import java.time.LocalDate
import java.time.LocalTime

/**
 * The header's second line, under the room's name: presence, members, who is typing, or «Connecting…». Its height is kept with or
 * without text. Only «Connecting…» is announced, once as it comes, and not as the line's first value: a chat opened offline would
 * say it on every opening. Every other line is read when it is focused, as iOS's label is (operator, 2026-12-13: typing «silent, as
 * on iOS»): who is typing, the members, presence, and the return from «Connecting…». Who is typing starts with moving [TypingDots],
 * which stand for the string's own «…». Typing and a direct chat's person online are in the accent; every other line, last seen,
 * Paused and Connecting included, is secondary. A change crossfades in [HEADER_CROSSFADE_MILLIS] (operator, 2026-12-12, as on iOS):
 * only the text fades, its place keeps its size, so the name above never moves. The system's animator duration scale governs it, as
 * every Compose animation: with «Remove animations» the line switches at once, which is Android's reduce motion.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun SpiralHeaderSubtitle(line: HeaderLine, modifier: Modifier = Modifier) {
    val style = ElementTheme.typography.fontBodySmRegular
    val first = remember { FirstLine() }
    if (first.line == null && line != HeaderLine.Empty) first.line = line
    // The first value's silence lasts until the first change: after it, «Connecting…» is said, also when it was that first value
    if (first.line != null && line != first.line) first.hasChanged = true
    val announces = first.hasChanged && line == HeaderLine.Connecting
    // The place of one line of the style, as its text measures it: empty, «Connecting…», words or dots, the line is as high
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val measured = remember(measurer, style, density) { with(density) { measurer.measure("Ag", style, maxLines = 1).size.height.toDp() } }
    val lineHeight = maxOf(style.lineHeight.toDp(), measured)
    Box(
        modifier = modifier
            .heightIn(min = lineHeight)
            .semantics { if (announces) liveRegion = LiveRegionMode.Polite },
    ) {
        // A transition's Crossfade, the one that takes a content key
        updateTransition(targetState = line, label = "header line").Crossfade(
            animationSpec = tween(HEADER_CROSSFADE_MILLIS),
            contentKey = ::crossfadeKey,
        ) { shown ->
            Row(
                // The line fading out is not read: TalkBack reads the one coming in, once
                modifier = if (shown == line) Modifier else Modifier.clearAndSetSemantics {},
            ) {
                LineContent(shown, style)
            }
        }
    }
}

@Composable
private fun RowScope.LineContent(line: HeaderLine, style: TextStyle) {
    val color = ElementTheme.colors.textSecondary
    // Who is typing, and a person online, are said in the accent, as in Telegram: 5.7:1 on the header in light and in dark
    // (SpiralHeaderTypingDotsTest, SpiralHeaderSubtitlePresenceTest)
    val accent = ElementTheme.colors.textActionAccent
    when (line) {
        HeaderLine.Empty -> Unit
        HeaderLine.Connecting -> Text(
            text = stringResource(SpiralStrings.screen_room_header_connecting),
            style = style,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        is HeaderLine.PresenceLine -> Text(
            text = line.text.toWords(LocalContext.current),
            style = style,
            color = if (line.text == PresenceText.Online) accent else color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        is HeaderLine.Members -> Text(
            text = pluralStringResource(CommonPlurals.common_member_count, line.count.toInt(), line.count.toInt()),
            style = style,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        HeaderLine.TypingInDm -> {
            TypingDots(style = style, color = accent)
            Text(
                text = typingStem(stringResource(SpiralStrings.screen_room_typing_dm_ios)),
                style = style,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        is HeaderLine.Typing -> {
            val names = when (line.names.size) {
                1 -> line.names[0]
                2 -> stringResource(R.string.screen_room_typing_two_members, line.names[0], line.names[1])
                else -> pluralStringResource(
                    R.plurals.screen_room_typing_many_members,
                    line.names.size - 2,
                    line.names[0],
                    line.names[1],
                    line.names.size - 2
                )
            }
            // The names give way, the ending never
            val parts = pluralStringResource(R.plurals.screen_room_typing_notification, line.names.size, NAMES).split(NAMES)
            val before = parts.getOrElse(0) { "" }
            val after = parts.getOrElse(1) { "" }
            TypingDots(style = style, color = accent)
            if (before.isNotEmpty()) Text(text = before, style = style, color = accent, maxLines = 1)
            Text(text = names, style = style, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Text(text = typingStem(after), style = style, color = accent, maxLines = 1)
        }
    }
}

/**
 * What a crossfade runs between, as iOS keys its line by its text: every change of the words fades, a new minute of «last seen» and
 * a new count included. Who is typing keeps one place, so its names change in it and the typing dots keep their wave.
 */
private fun crossfadeKey(line: HeaderLine): Any = when (line) {
    HeaderLine.TypingInDm, is HeaderLine.Typing -> TYPING_KEY
    else -> line
}

private const val TYPING_KEY = "typing"

private const val NAMES = "<>"

/** The crossfade's length, as iOS's. */
internal const val HEADER_CROSSFADE_MILLIS = 220

/** The first line with text this header showed; held outside the snapshot, as it only decides whether «Connecting…» is announced. */
private class FirstLine {
    var line: HeaderLine? = null
    var hasChanged = false
}

@PreviewsDayNight
@Composable
internal fun SpiralHeaderSubtitlePreview() = ElementPreview {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            HeaderLine.Members(6),
            HeaderLine.TypingInDm,
            HeaderLine.Typing(listOf("Helena Ortiz")),
            HeaderLine.Typing(listOf("Helena Ortiz", "Marcus Lee")),
            HeaderLine.Typing(listOf("Helena Ortiz with a very long name indeed", "Marcus Lee", "Jacob", "Priya")),
            HeaderLine.Empty,
        ).forEach { line ->
            Column {
                Text(text = "Design team", style = ElementTheme.typography.fontBodyLgMedium, color = ElementTheme.colors.textPrimary)
                SpiralHeaderSubtitle(line)
            }
        }
    }
}

/** A direct chat's line (W3 § 14): its person's presence, or the owner's paused agent. */
@PreviewsDayNight
@Composable
internal fun HeaderPresenceLinePreview() = ElementPreview {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            PresenceText.Online,
            PresenceText.JustNow,
            PresenceText.MinutesAgo(5),
            PresenceText.YesterdayAt(LocalTime.of(21, 10)),
            PresenceText.OnDate(LocalDate.of(2025, 3, 1), withYear = true),
            PresenceText.WithinWeek,
            PresenceText.Paused,
        ).forEach { text ->
            Column {
                Text(text = "Helena Ortiz", style = ElementTheme.typography.fontBodyLgMedium, color = ElementTheme.colors.textPrimary)
                SpiralHeaderSubtitle(HeaderLine.PresenceLine(text))
            }
        }
    }
}

/** «Connecting…» in the header (operator, 2026-12-12): a 1:1 chat with its two call buttons, and a group with its one. */
@PreviewsDayNight
@Composable
internal fun SpiralHeaderConnectingPreview() = ElementPreview {
    Column {
        listOf(
            "Helena Ortiz" to aStandByCallState(canStartCall = true, isDM = true),
            "Design team with a long name that does not fit" to aStandByCallState(canStartCall = true, isDM = false),
        ).forEach { (name, callState) ->
            MessagesViewTopBar(
                roomName = name,
                roomAvatar = anAvatarData(name = name, size = AvatarSize.TimelineRoom),
                isTombstoned = false,
                heroes = persistentListOf(),
                dmUserIdentityState = null,
                sharedHistoryIcon = SharedHistoryIcon.NONE,
                dmUserStatus = null,
                onRoomDetailsClick = {},
                onBackClick = {},
                isDm = callState.isDM,
                subtitle = { SpiralHeaderSubtitle(HeaderLine.Connecting) },
                menuActions = { MessagesMenuActions(roomCallState = callState, onJoinCallClick = {}) },
            )
        }
    }
}

/** The header's identity and shared-history badges, after the name on its line (operator 2026-12-13, as on iOS). */
internal const val HEADER_BADGES_TAG = "header-badges"

/** The verified badge sits on the name's line, as on iOS, above the presence line; a long name gives way to it. */
@PreviewsDayNight
@Composable
internal fun SpiralHeaderVerifiedPreview() = ElementPreview {
    Column {
        listOf(
            "Amara Okafor" to IdentityState.Verified,
            "Helena Ortiz with a name too long to fit the header" to IdentityState.Verified,
            "Rory Quinn" to IdentityState.VerificationViolation,
        ).forEach { (name, identityState) ->
            MessagesViewTopBar(
                roomName = name,
                roomAvatar = anAvatarData(name = name, size = AvatarSize.TimelineRoom),
                isTombstoned = false,
                heroes = persistentListOf(),
                dmUserIdentityState = identityState,
                sharedHistoryIcon = SharedHistoryIcon.NONE,
                dmUserStatus = null,
                onRoomDetailsClick = {},
                onBackClick = {},
                isDm = true,
                subtitle = { SpiralHeaderSubtitle(HeaderLine.PresenceLine(PresenceText.Online)) },
                menuActions = { MessagesMenuActions(roomCallState = aStandByCallState(canStartCall = true, isDM = true), onJoinCallClick = {}) },
            )
        }
    }
}
