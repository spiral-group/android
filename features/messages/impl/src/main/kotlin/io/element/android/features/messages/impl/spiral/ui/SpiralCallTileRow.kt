/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import io.element.android.features.messages.impl.spiral.calltile.SpiralCallTileState
import io.element.android.features.messages.impl.timeline.di.LocalTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.rememberPresenter
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallTileContent
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarRow
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.eventformatter.api.SpiralCallWords
import io.element.android.libraries.eventformatter.api.SpiralPlainText
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.ui.messages.rememberRoomMember
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * A call in the timeline (W3 § 9, W7 § 9): a card on the caller's side, as Rust says the call went (1.0.5). A running call this device
 * isn't in has Join; a direct call I missed is tapped to call back the same way. [onCall] starts or joins the room's call, voice when
 * its argument is true.
 */
@Composable
internal fun SpiralCallTileRow(
    event: TimelineItem.Event,
    content: SpiralCallTileContent,
    isInCallHere: Boolean,
    onCall: (isAudioCall: Boolean) -> Unit,
) {
    val presenter: Presenter<SpiralCallTileState> = LocalTimelineItemPresenterFactories.current.rememberPresenter(content)
    SpiralCallTileView(event, content, presenter.present(), isInCallHere, onCall)
}

@Composable
internal fun SpiralCallTileView(
    event: TimelineItem.Event,
    content: SpiralCallTileContent,
    state: SpiralCallTileState,
    isInCallHere: Boolean,
    onCall: (isAudioCall: Boolean) -> Unit,
) {
    val call = state.call
    val isVoice = call?.kind?.let { it == SpiralCall.Kind.Voice } ?: (content.notify.callIntent == CallIntent.AUDIO)
    val isOutgoing = call?.direction?.let { it == SpiralCall.Direction.Outgoing } ?: state.isOwnRing
    // In a group, an incoming tile says who rang: the name in it, the avatar beside it (W3 § 9)
    val starter = rememberRoomMember(event.senderId)?.displayName ?: event.safeSenderName
    val caller = if (!state.isDm && !isOutgoing) starter else null
    val avatar: (@Composable () -> Unit)? = caller?.let { { Avatar(avatarData = event.senderAvatar, avatarType = AvatarType.User) } }
    val resources = LocalContext.current.resources
    val words = remember(resources) { SpiralPlainText.Words { id, args -> resources.getString(id, *args) } }
    val running = call?.outcome as? SpiralCall.Outcome.Running
    if (call != null && (running != null || call.outcome == SpiralCall.Outcome.Ringing)) {
        // Who rings is in the call they ring for, though the room doesn't have it yet
        val members = if (running != null) content.notify.activeMembers else listOf(content.sender)
        RunningTile(
            event = event,
            running = running,
            // The same person counts once, however many devices they are in with
            members = members.distinct().toImmutableList(),
            title = SpiralCallWords.title(call, starter, words),
            starter = starter,
            isOutgoing = isOutgoing,
            isVoice = isVoice,
            caller = caller,
            isInCallHere = isInCallHere,
            onJoin = { onCall(isVoice) },
            avatar = avatar,
        )
    } else {
        EndedTile(
            event = event,
            // No answer: the plain ended tile
            call = call,
            isDm = state.isDm,
            title = call?.let { SpiralCallWords.title(it, starter, words) } ?: stringResource(SpiralStrings.screen_native_call_tile_ended),
            isOutgoing = isOutgoing,
            isVoice = isVoice,
            caller = caller,
            onCallBack = { onCall(isVoice) },
            avatar = avatar,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RunningTile(
    event: TimelineItem.Event,
    /** Null while it only rings: nothing to count, time or join. */
    running: SpiralCall.Outcome.Running?,
    members: ImmutableList<UserId>,
    title: String,
    starter: String,
    isOutgoing: Boolean,
    isVoice: Boolean,
    caller: String?,
    isInCallHere: Boolean,
    onJoin: () -> Unit,
    avatar: (@Composable () -> Unit)?,
) {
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
            CallMembers(members)
            if (running?.isGroup == true) {
                SpiralCardText(
                    text = when {
                        !running.isCallerAlone -> pluralStringResource(R.plurals.screen_timeline_active_call_joined_count, members.size, members.size)
                        isOutgoing -> stringResource(SpiralStrings.screen_native_call_tile_outgoing)
                        else -> stringResource(CommonStrings.common_user_started_a_call, starter)
                    },
                    color = ElementTheme.colors.textSecondary,
                )
            }
            running?.startedMillis?.let { startedMillis -> CallTimer(startedMillis) }
        }
        // Rust says whether there is somebody to join; this device already in the call is the app's to know (ANDROID-PLAN K3)
        if (running?.canJoin == true && !isInCallHere) JoinButton(onJoin)
    }
}

/** Up to three of the call's members, overlapping, as the read receipts are drawn. */
@Composable
private fun CallMembers(members: ImmutableList<UserId>) {
    val avatars = members.take(MAX_CALL_AVATARS).map { id ->
        val member = rememberRoomMember(id)
        AvatarData(id = id.value, name = member?.displayName, url = member?.avatarUrl, size = AvatarSize.TimelineReadReceipt)
    }
    if (avatars.isEmpty()) return
    // A line of the tile's text high, at any font size: the line a call's end puts in their place doesn't move the chat
    val lineHeight = with(LocalDensity.current) { ElementTheme.typography.fontBodySmRegular.lineHeight.toDp() }
    // Each face is a member named elsewhere on the tile; to TalkBack they are pictures, not words
    AvatarRow(
        avatarDataList = avatars.toImmutableList(),
        avatarType = AvatarType.User,
        modifier = Modifier
            .heightIn(min = lineHeight)
            .wrapContentHeight(Alignment.CenterVertically)
            .clearAndSetSemantics {},
    )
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
    call: SpiralCall?,
    isDm: Boolean,
    title: String,
    isOutgoing: Boolean,
    isVoice: Boolean,
    caller: String?,
    onCallBack: () -> Unit,
    avatar: (@Composable () -> Unit)?,
) {
    val outcome = call?.outcome
    // Rust's answer, a group's call too; never by the outcome
    val isMissed = call?.isMissed == true
    // A group's only looks missed: calling back would ring everyone in it (2026-12-22)
    val canCallBack = isMissed && isDm
    val line = listOfNotNull(
        call?.let(SpiralCallWords::length)?.let { callLengthText(it) },
        stringResource(SpiralStrings.screen_native_call_tile_not_joined).takeIf { outcome is SpiralCall.Outcome.Group && !outcome.isOwnJoined },
        stringResource(SpiralStrings.screen_native_call_tile_call_back).takeIf { canCallBack },
    ).joinToString(stringResource(SpiralStrings.common_call_length_separator))
    SpiralCard(
        icon = call.tileIcon(isVoice),
        iconDescription = null,
        title = title,
        time = event.sentTime,
        isCritical = isMissed,
        // Only a missed direct call is tapped: it calls back the same way (W3 § 9)
        onClick = onCallBack.takeIf { canCallBack },
        onClickLabel = stringResource(SpiralStrings.screen_native_call_tile_call_back).takeIf { canCallBack },
        isOutgoing = isOutgoing,
        // The caller of a call nobody answered missed nothing
        discFill = ElementTheme.colors.iconSecondary.takeIf { outcome == SpiralCall.Outcome.Cancelled },
        senderName = caller,
        avatar = avatar,
    ) {
        if (line.isNotEmpty()) SpiralCardText(text = line, color = ElementTheme.colors.textSecondary)
    }
}

/** The tile's own look: a declined or missed call hangs up, the rest is the handset or the camera. */
@Composable
private fun SpiralCall?.tileIcon(isVoice: Boolean): ImageVector = when (this?.let(SpiralCallWords::icon)) {
    SpiralCallWords.Icon.Declined, SpiralCallWords.Icon.Missed -> CompoundIcons.EndCall()
    else -> if (isVoice) CompoundIcons.VoiceCall() else CompoundIcons.VideoCall()
}

/** `2m 20s`, `1h 5s`, `25h 1m 1s`, `0s`, in the app's language (SpiralCallWords.lengthText). */
@Composable
internal fun callLengthText(length: Duration): String = SpiralCallWords.lengthText(length, LocalConfiguration.current.locales[0])
