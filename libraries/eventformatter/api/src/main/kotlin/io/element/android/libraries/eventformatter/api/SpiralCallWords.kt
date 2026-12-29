/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.eventformatter.api

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiral.timeline.CallLength
import io.element.android.libraries.ui.strings.CommonStrings
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Rust's answer for a call (`SpiralCall`, 1.0.5) in the app's words, for the chat's call tile and the room list's row alike (iOS
 * `CallNotificationRoomTimelineItem`, `RoomListCallLine`). Every case is a mapping: what the call amounts to is Rust's, never decided here.
 */
object SpiralCallWords {
    /** What the call's icon shows; each surface draws it in its own set. */
    enum class Icon {
        /** Ringing or going on. */
        Running,

        /** Someone else's ring that was answered. */
        Incoming,

        /** One's own ring, answered or not. */
        Outgoing,

        /** Someone else's ring I missed, a DM's or a group's (`isMissed`). */
        Missed,

        /** A DM's decline, and one's own decline of a group call nobody else joined. */
        Declined,

        /** A group call, one someone else declined that nobody joined, and a call the facts say no more about. */
        Plain,
    }

    /** The colour of the words and the icon: a missed call is critical, a running one success, the rest secondary. */
    enum class Tone { Secondary, Critical, Success }

    /**
     * The call's title. A running call's is the call's, not the room's: one's own ring nobody joined yet reads as an outgoing call, someone
     * else's as [callerName] starting it.
     *
     * Someone else's ring that still rings says what Rust knows and no more, a group's too: they rang. No call in progress, no length, no
     * clock and nothing to join.
     *
     * A missed group call comes as a group call, declined or ended with [SpiralCall.isMissed]: Rust's «missed» is a direct chat's alone.
     */
    fun title(call: SpiralCall, callerName: String, words: SpiralPlainText.Words): String = when (val outcome = call.outcome) {
        is SpiralCall.Outcome.Running -> when {
            outcome.isGroup -> words.get(CommonStrings.common_group_call_in_progress)
            outcome.isCallerAlone -> if (call.isOutgoing) {
                words.get(SpiralStrings.screen_native_call_tile_outgoing)
            } else {
                words.get(CommonStrings.common_user_started_a_call, callerName)
            }
            else -> words.get(CommonStrings.common_call_in_progress)
        }
        SpiralCall.Outcome.Ringing -> words.get(CommonStrings.common_user_started_a_call, callerName)
        is SpiralCall.Outcome.Declined -> words.get(if (outcome.isByMe) CommonStrings.common_call_you_declined else CommonStrings.common_call_declined)
        SpiralCall.Outcome.Missed -> words.get(SpiralStrings.screen_native_call_tile_missed)
        SpiralCall.Outcome.Cancelled -> words.get(SpiralStrings.screen_native_call_tile_cancelled)
        is SpiralCall.Outcome.Answered -> words.get(
            if (call.isOutgoing) SpiralStrings.screen_native_call_tile_outgoing else SpiralStrings.screen_native_call_tile_incoming
        )
        is SpiralCall.Outcome.Group -> words.get(
            if (call.isMissed) SpiralStrings.screen_native_call_tile_missed_group else SpiralStrings.screen_native_call_tile_group
        )
        is SpiralCall.Outcome.GroupDeclined,
        SpiralCall.Outcome.Ended -> words.get(
            if (call.isMissed) SpiralStrings.screen_native_call_tile_missed_group else SpiralStrings.screen_native_call_tile_ended
        )
    }

    /** The Calls tab's title of a call: the tile's, but that a ring is «Incoming call», as the row is already titled with who rings. */
    fun historyTitle(call: SpiralCall, callerName: String, words: SpiralPlainText.Words): String = when (call.outcome) {
        SpiralCall.Outcome.Ringing -> words.get(SpiralStrings.screen_native_call_tile_incoming)
        else -> title(call, callerName, words)
    }

    /** How long an ended call was: an answered DM call's, a group call's; null for the rest and when Rust doesn't know both ends. */
    fun length(call: SpiralCall): Duration? = when (val outcome = call.outcome) {
        is SpiralCall.Outcome.Answered -> outcome.lengthSecs?.seconds
        is SpiralCall.Outcome.Group -> outcome.lengthSecs?.seconds
        else -> null
    }

    /**
     * The room list's line (concept A): the tile's title, then its [listLengthText] after the language's separator, as «Incoming call · 4m»
     * (`common_call_length_separator`, iOS's: «، » in Arabic-script languages, whose digits a dot would join).
     */
    fun rowLine(call: SpiralCall, callerName: String, locale: Locale, words: SpiralPlainText.Words): String =
        withLength(title(call, callerName, words), call, words) { listLengthText(it, locale) }

    /**
     * The Calls tab's line, as [rowLine] with [historyTitle]; it may take a second line, which has the whole length and its dot beside the
     * title's last word: a line neither ends nor begins with the dot.
     */
    fun historyLine(call: SpiralCall, callerName: String, locale: Locale, words: SpiralPlainText.Words): String {
        val title = historyTitle(call, callerName, words)
        val length = length(call) ?: return title
        val separator = words.get(SpiralStrings.common_call_length_separator)
        // Arabic's «، » has no space before it
        val dot = if (separator.startsWith(' ')) separator.replace(' ', NO_BREAK_SPACE) else separator
        return title + dot + listLengthText(length, locale)
    }

    private fun withLength(title: String, call: SpiralCall, words: SpiralPlainText.Words, lengthText: (Duration) -> String): String =
        listOfNotNull(title, length(call)?.let(lengthText)).joinToString(words.get(SpiralStrings.common_call_length_separator))

    fun icon(call: SpiralCall): Icon {
        if (call.isMissed) return Icon.Missed
        return when (val outcome = call.outcome) {
            is SpiralCall.Outcome.Running,
            SpiralCall.Outcome.Ringing -> Icon.Running
            is SpiralCall.Outcome.Answered -> if (call.isOutgoing) Icon.Outgoing else Icon.Incoming
            // The caller missed nothing
            SpiralCall.Outcome.Cancelled -> Icon.Outgoing
            is SpiralCall.Outcome.Declined -> Icon.Declined
            is SpiralCall.Outcome.GroupDeclined -> if (outcome.isByMe) Icon.Declined else Icon.Plain
            // Missed is `isMissed`'s to say, never the outcome's
            SpiralCall.Outcome.Missed,
            is SpiralCall.Outcome.Group,
            SpiralCall.Outcome.Ended -> Icon.Plain
        }
    }

    fun tone(call: SpiralCall): Tone = when {
        call.isMissed -> Tone.Critical
        call.outcome is SpiralCall.Outcome.Running || call.outcome == SpiralCall.Outcome.Ringing -> Tone.Success
        else -> Tone.Secondary
    }

    /**
     * The exact length, for the call's tile in its chat: `2m 20s`, `1h 5s`, `25h 1m 1s`, `0s`. Zero units are dropped, fractions cut, and hours
     * never rolled into days (W3 § 9).
     *
     * English in ICU's narrow units, as iOS's `.abbreviated` reads; every other language in its short ones (`1 хв і 29 с`), because the
     * narrow ones cut many languages' units to a lone letter (`1х і 29с`, Greek `1 λ 29 δ`, Latin letters in Persian; operator, 2026-12-20).
     */
    fun lengthText(length: Duration, locale: Locale): String =
        lengthText(length, locale, widthOf(locale))

    private fun widthOf(locale: Locale) =
        if (locale.language == Locale.ENGLISH.language) MeasureFormat.FormatWidth.NARROW else MeasureFormat.FormatWidth.SHORT

    /**
     * A length as the lists have it, the Calls tab and the chat list (operator, 2026-12-23; iOS the same): the whole minutes that passed,
     * `4m`, `1h 5m`, and seconds only under one, `29s`. Each unit is the system's, as wide as in [lengthText], with nothing between two of
     * them, no «і» and no comma: `1 год 5 хв`. It never breaks in two.
     */
    fun listLengthText(length: Duration, locale: Locale): String {
        val format = MeasureFormat.getInstance(locale, widthOf(locale))
        return measures(length.inLists()).joinToString(NO_BREAK_SPACE.toString()) { format.format(it) }.replace(' ', NO_BREAK_SPACE)
    }

    /** [listLengthText] for a screen reader, its units in full: `1 hour, 5 minutes`. */
    fun spokenListLengthText(length: Duration, locale: Locale): String = lengthText(length.inLists(), locale, MeasureFormat.FormatWidth.WIDE)

    /** [rowLine] of a call that has a length, for a screen reader: `Incoming call, 4 minutes`. Null for one without: it reads as it is written. */
    fun spokenRowLine(call: SpiralCall, locale: Locale, words: SpiralPlainText.Words): String? = length(call)?.let {
        // No title of a call with a length names the caller
        listOf(title(call, callerName = "", words), spokenListLengthText(it, locale)).joinToString()
    }

    private fun Duration.inLists(): Duration = if (this < 1.minutes) this else inWholeMinutes.minutes

    private fun lengthText(length: Duration, locale: Locale, width: MeasureFormat.FormatWidth): String =
        MeasureFormat.getInstance(locale, width).formatMeasures(*measures(length).toTypedArray())

    private fun measures(length: Duration): List<Measure> = CallLength.of(length).let { parts ->
        listOfNotNull(
            parts.hours?.let { Measure(it, MeasureUnit.HOUR) },
            parts.minutes?.let { Measure(it, MeasureUnit.MINUTE) },
            parts.seconds?.let { Measure(it, MeasureUnit.SECOND) },
        )
    }

    private const val NO_BREAK_SPACE = '\u00A0'

    private val SpiralCall.isOutgoing get() = direction == SpiralCall.Direction.Outgoing
}
