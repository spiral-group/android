/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.R
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallTileContent
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarRow
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.ui.messages.rememberRoomMember
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiral.timeline.CallLength
import io.element.android.libraries.spiral.timeline.CallOutcome
import io.element.android.libraries.spiral.timeline.CallTile
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * A call in the timeline (W3 § 9, W7 § 9): a card on the caller's side. Whether the room is a DM is read here, not baked into the row,
 * so an agent joining a chat doesn't make its calls group calls until the row is rebuilt. A running call this device isn't in has Join; a
 * missed one is tapped to call back the same way. [onCall] starts or joins the room's call, voice when its argument is true.
 */
@Composable
internal fun SpiralCallTileRow(
    event: TimelineItem.Event,
    content: SpiralCallTileContent,
    isDm: Boolean,
    ownUserId: UserId,
    isInCallHere: Boolean,
    onCall: (isAudioCall: Boolean) -> Unit,
) {
    val tile = remember(content.facts, isDm, ownUserId) { CallTile.resolve(content.facts, isDm, ownUserId.value) }
    val isOutgoing = content.facts.sender == ownUserId.value
    // In a group, an incoming tile says who rang: the name in it, the avatar beside it (W3 § 9)
    val caller = if (!isDm && !isOutgoing) rememberRoomMember(event.senderId)?.displayName ?: event.safeSenderName else null
    val avatar: (@Composable () -> Unit)? = caller?.let { { Avatar(avatarData = event.senderAvatar, avatarType = AvatarType.User) } }
    when (tile) {
        is CallTile.Running -> RunningTile(
            event,
            tile,
            isOutgoing,
            content.facts.isVoice,
            caller,
            isInCallHere,
            onJoin = { onCall(content.facts.isVoice) },
            avatar
        )
        is CallTile.Ended -> EndedTile(event, tile, content.facts.isVoice, caller, onCallBack = { onCall(content.facts.isVoice) }, avatar)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RunningTile(
    event: TimelineItem.Event,
    tile: CallTile.Running,
    isOutgoing: Boolean,
    isVoice: Boolean,
    caller: String?,
    isInCallHere: Boolean,
    onJoin: () -> Unit,
    avatar: (@Composable () -> Unit)?,
) {
    val starter = rememberRoomMember(event.senderId)?.displayName ?: event.safeSenderName
    val title = when {
        tile.isGroup -> stringResource(CommonStrings.common_group_call_in_progress)
        tile.isCallerAlone -> stringResource(CommonStrings.common_user_started_a_call, starter)
        else -> stringResource(CommonStrings.common_call_in_progress)
    }
    SpiralCard(
        icon = if (isVoice) CompoundIcons.VoiceCall() else CompoundIcons.VideoCall(),
        iconDescription = null,
        title = title,
        time = event.sentTime,
        isCritical = false,
        onClick = null,
        onClickLabel = null,
        isOutgoing = isOutgoing,
        senderName = caller,
        avatar = avatar,
    ) {
        // Who is in it, up to three faces, then the group's count, then the clock (iOS `ActiveCallTimelineItemView`)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            CallMembers(tile.members.toImmutableList())
            if (tile.isGroup) {
                SpiralCardText(
                    text = if (tile.isCallerAlone) {
                        stringResource(CommonStrings.common_user_started_a_call, starter)
                    } else {
                        pluralStringResource(R.plurals.screen_timeline_active_call_joined_count, tile.members.size, tile.members.size)
                    },
                    color = ElementTheme.colors.textSecondary,
                )
            }
            tile.startedTs?.let { startedTs -> CallTimer(startedTs) }
        }
        // Not by the account's membership: only this device in the call hides Join (ANDROID-PLAN K3, the device rule)
        if (!isInCallHere) JoinButton(onJoin)
    }
}

/** Up to three of the call's members, overlapping, as the read receipts are drawn. */
@Composable
private fun CallMembers(members: ImmutableList<String>) {
    val avatars = members.take(MAX_CALL_AVATARS).map { id ->
        val member = rememberRoomMember(UserId(id))
        AvatarData(id = id, name = member?.displayName, url = member?.avatarUrl, size = AvatarSize.TimelineReadReceipt)
    }
    if (avatars.isEmpty()) return
    // Each face is a member named elsewhere on the tile; to TalkBack they are pictures, not words
    AvatarRow(avatarDataList = avatars.toImmutableList(), avatarType = AvatarType.User, modifier = Modifier.clearAndSetSemantics {})
}

/** Join, as iOS's: the tile's full width, a capsule in the primary action's colour. */
@Composable
private fun JoinButton(onJoin: () -> Unit) {
    Text(
        text = stringResource(CommonStrings.action_join),
        style = ElementTheme.typography.fontBodyMdMedium,
        color = ElementTheme.colors.textOnSolidPrimary,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .padding(top = 6.dp)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(ElementTheme.colors.bgActionPrimaryRest)
            .clickable(role = Role.Button, onClick = onJoin)
            .wrapContentHeight(Alignment.CenterVertically)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** The time since the call was answered, as a clock (0:42, 1:04:12), once a second; only the text changes. */
@Composable
private fun CallTimer(startedTs: Long) {
    // A preview or a snapshot draws a still clock, as iOS's tests do
    if (LocalInspectionMode.current) return SpiralCardText(text = callClock(Duration.ZERO), color = ElementTheme.colors.textSecondary)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedTs) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1.seconds)
        }
    }
    SpiralCardText(text = callClock((now - startedTs).coerceAtLeast(0).milliseconds), color = ElementTheme.colors.textSecondary)
}

/** A running call's clock: 0:42, 4:12, 1:04:12 (iOS `Text(_, style: .timer)`). */
internal fun callClock(elapsed: Duration): String = elapsed.toComponents { hours, minutes, seconds, _ ->
    if (hours > 0) "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds) else "%d:%02d".format(Locale.ROOT, minutes, seconds)
}

private const val MAX_CALL_AVATARS = 3

@Composable
private fun EndedTile(
    event: TimelineItem.Event,
    tile: CallTile.Ended,
    isVoice: Boolean,
    caller: String?,
    onCallBack: () -> Unit,
    avatar: (@Composable () -> Unit)?,
) {
    val outcome = tile.outcome
    val length = when (outcome) {
        is CallOutcome.Answered -> outcome.length
        is CallOutcome.Group -> outcome.length
        else -> null
    }
    val line = listOfNotNull(
        length?.let { callLengthText(it) },
        stringResource(SpiralStrings.screen_native_call_tile_not_joined).takeIf { outcome is CallOutcome.Group && !outcome.didIJoin },
        stringResource(SpiralStrings.screen_native_call_tile_call_back).takeIf { tile.canCallBack },
    ).joinToString(" · ")
    SpiralCard(
        icon = tile.icon.vector(isVoice),
        iconDescription = null,
        title = stringResource(tile.title.text()),
        time = event.sentTime,
        isCritical = tile.canCallBack,
        // Only a missed call is tapped: it calls back the same way (W3 § 9)
        onClick = onCallBack.takeIf { tile.canCallBack },
        onClickLabel = stringResource(SpiralStrings.screen_native_call_tile_call_back).takeIf { tile.canCallBack },
        isOutgoing = tile.isOutgoing,
        // The caller of a call nobody answered missed nothing
        discFill = ElementTheme.colors.iconSecondary.takeIf { outcome == CallOutcome.Cancelled },
        senderName = caller,
        avatar = avatar,
    ) {
        if (line.isNotEmpty()) SpiralCardText(text = line, color = ElementTheme.colors.textSecondary)
    }
}

private fun CallTile.Title.text(): Int = when (this) {
    CallTile.Title.Declined -> CommonStrings.common_call_declined
    CallTile.Title.DeclinedByMe -> CommonStrings.common_call_you_declined
    CallTile.Title.Missed -> SpiralStrings.screen_native_call_tile_missed
    CallTile.Title.Cancelled -> SpiralStrings.screen_native_call_tile_cancelled
    CallTile.Title.Outgoing -> SpiralStrings.screen_native_call_tile_outgoing
    CallTile.Title.Incoming -> SpiralStrings.screen_native_call_tile_incoming
    CallTile.Title.Group -> SpiralStrings.screen_native_call_tile_group
    CallTile.Title.Ended -> SpiralStrings.screen_native_call_tile_ended
}

@Composable
private fun CallTile.Icon.vector(isVoice: Boolean): ImageVector = when (this) {
    CallTile.Icon.Declined -> CompoundIcons.EndCall()
    CallTile.Icon.Missed -> CompoundIcons.EndCall()
    CallTile.Icon.Outgoing, CallTile.Icon.Plain -> if (isVoice) CompoundIcons.VoiceCall() else CompoundIcons.VideoCall()
}

/** `2m 20s`, `1h 5s`, `25h 1m 1s`, `0s`: zero units dropped, fractions cut, hours never rolled into days (W3 § 9). */
@Composable
internal fun callLengthText(length: Duration): String {
    val locale = LocalConfiguration.current.locales[0]
    return formatCallLength(length, locale)
}

internal fun formatCallLength(length: Duration, locale: Locale): String {
    val parts = CallLength.of(length)
    val measures = listOfNotNull(
        parts.hours?.let { Measure(it, MeasureUnit.HOUR) },
        parts.minutes?.let { Measure(it, MeasureUnit.MINUTE) },
        parts.seconds?.let { Measure(it, MeasureUnit.SECOND) },
    )
    return MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.NARROW).formatMeasures(*measures.toTypedArray())
}
