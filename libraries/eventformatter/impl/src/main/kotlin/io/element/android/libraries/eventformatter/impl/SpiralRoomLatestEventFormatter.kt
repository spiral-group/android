/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.eventformatter.impl

import android.content.res.Resources
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.eventformatter.api.RoomLatestEventFormatter
import io.element.android.libraries.eventformatter.api.SpiralCallWords
import io.element.android.libraries.eventformatter.api.SpiralPlainText
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.roomlist.LatestEventValue
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.api.timeline.item.event.UnableToDecryptContent
import io.element.android.libraries.matrix.api.timeline.item.event.UtdCause
import io.element.android.libraries.matrix.api.timeline.item.event.getDisambiguatedDisplayName
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.services.toolbox.api.strings.StringProvider
import java.util.Locale

/**
 * The line of a chat's last event where iOS says something else than Element (W10 § 5.2), and Element's for the rest. A post, a draft
 * and a notice of an agent say their body until the SDK and the timeline know them (A5, A15). An agent's tools change reads as the
 * timeline's row for it, as on iOS. A post's move reads as the SDK's line of it. A call reads as Rust's answer for it.
 */
@ContributesBinding(SessionScope::class, replaces = [DefaultRoomLatestEventFormatter::class])
class SpiralRoomLatestEventFormatter(
    private val defaultFormatter: DefaultRoomLatestEventFormatter,
    private val sp: StringProvider,
    private val resources: Resources,
) : RoomLatestEventFormatter {
    override fun format(
        latestEvent: LatestEventValue.Local,
        isDmRoom: Boolean,
    ): CharSequence? = latestEvent.spiralCall?.let { callLine(it, latestEvent.senderId, latestEvent.senderProfile) }
        ?: latestEvent.content.spiralText()
            ?.fromSender(latestEvent.senderId, latestEvent.senderProfile, isOutgoing = true, isDmRoom = isDmRoom)
        ?: defaultFormatter.format(latestEvent, isDmRoom)

    override fun format(
        latestEvent: LatestEventValue.Remote,
        isDmRoom: Boolean,
    ): CharSequence? = latestEvent.spiralCall?.let { callLine(it, latestEvent.senderId, latestEvent.senderProfile) }
        ?: latestEvent.spiralRowText()
        ?: latestEvent.spiralMoveLineText()
        ?: latestEvent.content.spiralText()
            ?.fromSender(latestEvent.senderId, latestEvent.senderProfile, isOutgoing = latestEvent.isOwn, isDmRoom = isDmRoom)
        ?: defaultFormatter.format(latestEvent, isDmRoom)

    /** The timeline's row, where the SDK drew one (an agent's tools change): it names its actor, so no sender prefix, in any room. */
    private fun LatestEventValue.Remote.spiralRowText(): String? = spiralRow?.let { row ->
        SpiralPlainText.latestRow(
            row = row,
            agentName = senderProfile.getDisambiguatedDisplayName(senderId),
            // The language the app's strings are in, for a translate tool's language name
            locale = Locale.getDefault(),
            words = words,
        )
    }

    /**
     * A post's move, as the SDK words it and decides whom to name (the mover in every room, DMs included, since spiral.21): after the mover
     * as a message row's sender prefix, «You» for one's own, the SDK's name as it is otherwise, already isolated and disambiguated.
     */
    private fun LatestEventValue.Remote.spiralMoveLineText(): CharSequence? = spiralMoveLine?.let { move ->
        val sender = move.sender ?: return@let move.line
        move.line.prefixWith(if (sender.isOwn) sp.getString(CommonStrings.common_you) else sender.displayName)
    }

    private val words = SpiralPlainText.Words { id, args -> sp.getString(id, *args) }

    /**
     * A call, as Rust says it went (1.0.5, the room list design's concept A): the tile's own words, then its length after a dot, with no
     * sender prefix in any room; a ring nobody joined yet names who rang. The row draws its icon before it.
     */
    private fun callLine(call: SpiralCall, senderId: UserId, senderProfile: ProfileDetails): String = SpiralCallWords.rowLine(
        call = call,
        callerName = senderProfile.getDisambiguatedDisplayName(senderId).bidiIsolate(),
        // The language the app's strings are in (its configuration's, as the tile's), for the length's units
        locale = resources.configuration.locales[0],
        words = words,
    )

    /** Null for what Element says. */
    private fun EventContent.spiralText(): String? = when (this) {
        // A call Rust has no answer for: how it went isn't known on this device
        is CallNotifyContent -> sp.getString(CommonStrings.common_call_started)
        is UnableToDecryptContent -> sp.getString(reason())
        else -> null
    }

    private fun CharSequence.fromSender(
        senderId: UserId,
        senderProfile: ProfileDetails,
        isOutgoing: Boolean,
        isDmRoom: Boolean,
    ): CharSequence = when {
        isDmRoom -> this
        isOutgoing -> prefixWith(sp.getString(CommonStrings.common_you))
        else -> prefixWith(senderProfile.getDisambiguatedDisplayName(senderId).bidiIsolate())
    }
}

private fun UnableToDecryptContent.reason(): Int = when ((data as? UnableToDecryptContent.Data.MegolmV1AesSha2)?.utdCause) {
    UtdCause.SentBeforeWeJoined -> SpiralStrings.spiral_common_unable_to_decrypt_no_access
    UtdCause.VerificationViolation -> SpiralStrings.spiral_common_unable_to_decrypt_verification_violation
    UtdCause.UnsignedDevice,
    UtdCause.UnknownDevice -> SpiralStrings.spiral_common_unable_to_decrypt_insecure_device
    UtdCause.Unknown,
    UtdCause.Malformed,
    UtdCause.HistoricalMessageAndBackupIsDisabled,
    UtdCause.HistoricalMessageAndDeviceIsUnverified,
    UtdCause.WithheldUnverifiedOrInsecureDevice,
    UtdCause.WithheldBySender,
    null -> CommonStrings.common_waiting_for_decryption_key
}
