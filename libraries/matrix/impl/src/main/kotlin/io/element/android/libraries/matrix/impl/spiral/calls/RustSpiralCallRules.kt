/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRules
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import org.matrix.rustcomponents.sdk.RtcCallOutcome
import org.matrix.rustcomponents.sdk.SpiralCallDirection
import org.matrix.rustcomponents.sdk.SpiralCallKind
import org.matrix.rustcomponents.sdk.SpiralCallOutcome
import org.matrix.rustcomponents.sdk.TimelineItemContent
import org.matrix.rustcomponents.sdk.spiralCallMediaIsUnencrypted
import org.matrix.rustcomponents.sdk.spiralCallOfContent
import org.matrix.rustcomponents.sdk.spiralCallStartRings
import org.matrix.rustcomponents.sdk.SpiralCall as RustSpiralCall

/**
 * Rust's call rules (`spiral_call_of_content`, 1.0.5; `spiral_call_media_is_unencrypted`, spiral.7; `spiral_call_start_rings`,
 * spiral.8), and nothing else: the call's content goes back to the SDK as the timeline gave it, and the answer
 * comes back case for case, so a case the SDK adds fails this build, never a person.
 */
@ContributesBinding(AppScope::class)
class RustSpiralCallRules(
    private val mediaIsUnencrypted: (Boolean, Boolean) -> Boolean = ::spiralCallMediaIsUnencrypted,
    private val callStartRings: (Boolean, List<String>?, String) -> Boolean = ::spiralCallStartRings,
    private val callOfContent: (String, String, Boolean, ULong, Boolean, TimelineItemContent) -> RustSpiralCall? = ::spiralCallOfContent,
) : SpiralCallRules {
    override fun isMediaUnencrypted(isCallEncrypted: Boolean, isTrackEncrypted: Boolean): Boolean = mediaIsUnencrypted(isCallEncrypted, isTrackEncrypted)

    override fun startRings(isAnswer: Boolean, participants: List<UserId>?, ownUserId: UserId): Boolean =
        callStartRings(isAnswer, participants?.map { it.value }, ownUserId.value)

    override fun callOf(
        sender: UserId,
        ownUserId: UserId,
        isDm: Boolean,
        ringTsMillis: Long,
        sendFailed: Boolean,
        content: CallNotifyContent,
    ): SpiralCall? = callOfContent(
        sender.value,
        ownUserId.value,
        isDm,
        ringTsMillis.coerceAtLeast(0).toULong(),
        sendFailed,
        content.toRust(),
    )?.map()
}

/** The timeline's `RtcNotification` as the SDK gave it (`TimelineEventContentMapper`), back in the SDK's own type. */
internal fun CallNotifyContent.toRust() = TimelineItemContent.RtcNotification(
    callIntent = when (callIntent) {
        CallIntent.AUDIO -> "audio"
        CallIntent.VIDEO -> "video"
    },
    declinedBy = declinedBy.map { it.value },
    activeMembers = activeMembers.map { it.value },
    callStartTsMillis = callStartTsMillis?.coerceAtLeast(0)?.toULong(), // a timestamp from a malformed event, as the ring's
    isJoined = isJoined,
    notificationType = notificationType,
    lifetimeMs = lifetimeMillis?.toULong(),
    outcome = RtcCallOutcome(
        answeredBy = outcome?.answeredBy.orEmpty().map { it.value },
        answeredTsMillis = outcome?.answeredTimestamp?.toULong(),
        joinedBy = outcome?.joinedBy.orEmpty().map { it.value },
        firstJoinedTsMillis = outcome?.firstJoinedTimestamp?.toULong(),
        ownUserJoined = outcome?.ownUserJoined ?: false,
        endedTsMillis = outcome?.endedTimestamp?.toULong(),
        agentsAnswer = outcome?.agentsAnswer ?: false,
    ),
)

internal fun RustSpiralCall.map() = SpiralCall(
    outcome = when (val outcome = outcome) {
        SpiralCallOutcome.Ringing -> SpiralCall.Outcome.Ringing
        is SpiralCallOutcome.Running -> SpiralCall.Outcome.Running(
            startedMillis = outcome.startedTsMillis?.toLong(),
            isGroup = outcome.isGroup,
            isCallerAlone = outcome.callerAlone,
            isOwnInCall = outcome.ownInCall,
            canJoin = outcome.canJoin,
        )
        is SpiralCallOutcome.Declined -> SpiralCall.Outcome.Declined(isByMe = outcome.byMe)
        SpiralCallOutcome.Missed -> SpiralCall.Outcome.Missed
        SpiralCallOutcome.Cancelled -> SpiralCall.Outcome.Cancelled
        is SpiralCallOutcome.Answered -> SpiralCall.Outcome.Answered(lengthSecs = outcome.lengthSecs?.toLong())
        is SpiralCallOutcome.Group -> SpiralCall.Outcome.Group(lengthSecs = outcome.lengthSecs?.toLong(), isOwnJoined = outcome.ownJoined)
        is SpiralCallOutcome.GroupDeclined -> SpiralCall.Outcome.GroupDeclined(isByMe = outcome.byMe)
        SpiralCallOutcome.Ended -> SpiralCall.Outcome.Ended
    },
    kind = kind.map(),
    direction = when (direction) {
        SpiralCallDirection.INCOMING -> SpiralCall.Direction.Incoming
        SpiralCallDirection.OUTGOING -> SpiralCall.Direction.Outgoing
    },
    isMissed = isMissed,
    ringsUntilMillis = ringsUntilTsMillis?.toLong(),
)

internal fun SpiralCallKind.map(): SpiralCall.Kind = when (this) {
    SpiralCallKind.VOICE -> SpiralCall.Kind.Voice
    SpiralCallKind.VIDEO -> SpiralCall.Kind.Video
}
