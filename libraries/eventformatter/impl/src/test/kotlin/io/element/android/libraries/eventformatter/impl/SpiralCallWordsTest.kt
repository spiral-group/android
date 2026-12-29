/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.eventformatter.impl

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.eventformatter.api.SpiralCallWords
import io.element.android.libraries.eventformatter.api.SpiralCallWords.Icon
import io.element.android.libraries.eventformatter.api.SpiralCallWords.Tone
import io.element.android.libraries.eventformatter.api.SpiralPlainText
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall.Direction.Incoming
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall.Direction.Outgoing
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Every answer of Rust's with its icon and colour, as iOS's `RoomListCallLineTests` draw them; the words are the formatter's test. */
class SpiralCallWordsTest : RobolectricTest() {
    @Test
    fun `every outcome has its icon and colour, voice or video`() {
        fun running(isGroup: Boolean, isCallerAlone: Boolean) = SpiralCall.Outcome.Running(null, isGroup, isCallerAlone, isOwnInCall = false, canJoin = true)
        val cases = listOf(
            Triple(running(isGroup = false, isCallerAlone = true), Incoming, Icon.Running to Tone.Success),
            Triple(running(isGroup = false, isCallerAlone = true), Outgoing, Icon.Running to Tone.Success),
            Triple(running(isGroup = true, isCallerAlone = false), Incoming, Icon.Running to Tone.Success),
            Triple(SpiralCall.Outcome.Ringing, Incoming, Icon.Running to Tone.Success),
            Triple(SpiralCall.Outcome.Missed, Incoming, Icon.Plain to Tone.Secondary),
            Triple(SpiralCall.Outcome.Answered(89), Incoming, Icon.Incoming to Tone.Secondary),
            Triple(SpiralCall.Outcome.Answered(1458), Outgoing, Icon.Outgoing to Tone.Secondary),
            Triple(SpiralCall.Outcome.Cancelled, Outgoing, Icon.Outgoing to Tone.Secondary),
            Triple(SpiralCall.Outcome.Declined(isByMe = true), Incoming, Icon.Declined to Tone.Secondary),
            Triple(SpiralCall.Outcome.Declined(isByMe = false), Outgoing, Icon.Declined to Tone.Secondary),
            Triple(SpiralCall.Outcome.GroupDeclined(isByMe = true), Incoming, Icon.Declined to Tone.Secondary),
            Triple(SpiralCall.Outcome.GroupDeclined(isByMe = false), Incoming, Icon.Plain to Tone.Secondary),
            Triple(SpiralCall.Outcome.Group(725, isOwnJoined = true), Incoming, Icon.Plain to Tone.Secondary),
            Triple(SpiralCall.Outcome.Group(725, isOwnJoined = false), Outgoing, Icon.Plain to Tone.Secondary),
            Triple(SpiralCall.Outcome.Ended, Incoming, Icon.Plain to Tone.Secondary),
        )
        for ((outcome, direction, look) in cases) {
            SpiralCall.Kind.entries.forEach { kind ->
                val call = SpiralCall(outcome, kind, direction, isMissed = false, ringsUntilMillis = null)
                assertWithMessage("$call").that(SpiralCallWords.icon(call) to SpiralCallWords.tone(call)).isEqualTo(look)
                // Missed is `isMissed`'s to say, whatever the outcome, «missed» too
                val missed = call.copy(isMissed = true)
                assertWithMessage("$missed").that(SpiralCallWords.icon(missed) to SpiralCallWords.tone(missed)).isEqualTo(Icon.Missed to Tone.Critical)
            }
        }
    }

    @Test
    fun `a length in a list is the whole minutes that passed, and seconds only under one`() {
        val lengths = listOf(0.seconds, 59.seconds + 900.milliseconds, 1.minutes, 4.minutes + 59.seconds, 1.hours, 1.hours + 5.minutes + 7.seconds, 25.hours)
        fun text(length: Duration, language: String): String {
            val text = SpiralCallWords.listLengthText(length, Locale.forLanguageTag(language))
            assertWithMessage("$language: it never breaks in two").that(text).doesNotContain(" ")
            return text.replace('\u00A0', ' ')
        }
        fun texts(language: String) = lengths.map { text(it, language) }
        assertThat(texts("en")).containsExactly("0s", "59s", "1m", "4m", "1h", "1h 5m", "25h").inOrder()
        assertThat(texts("uk")).containsExactly("0 с", "59 с", "1 хв", "4 хв", "1 год", "1 год 5 хв", "25 год").inOrder()
        // Its own digits
        assertThat(texts("fa")).containsExactly("۰ ثانیه", "۵۹ ثانیه", "۱ دقیقه", "۴ دقیقه", "۱ ساعت", "۱ ساعت ۵ دقیقه", "۲۵ ساعت").inOrder()
        // Nothing stands between the units, whatever the language puts there: iPhone's examples
        mapOf("de" to "1 Std. 5 Min.", "fr" to "1 h 5 min", "pl" to "1 godz. 5 min").forEach { (language, expected) ->
            assertWithMessage(language).that(text(1.hours + 5.minutes, language).replace('\u202F', ' ')).isEqualTo(expected)
        }
    }

    @Test
    fun `a screen reader says a list's length as it is written, its units in full`() {
        fun spoken(length: Duration, language: String = "en") = SpiralCallWords.spokenListLengthText(length, Locale.forLanguageTag(language))
        assertThat(spoken(29.seconds)).isEqualTo("29 seconds")
        assertThat(spoken(4.minutes + 59.seconds)).isEqualTo("4 minutes")
        assertThat(spoken(1.hours + 5.minutes + 7.seconds)).isEqualTo("1 hour, 5 minutes")
        assertThat(spoken(4.minutes + 59.seconds, "uk")).isEqualTo("4 хвилини")
        assertThat(spoken(1.hours + 5.minutes, "uk")).isEqualTo("1 година і 5 хвилин")

        val words = SpiralPlainText.Words { id, _ -> if (id == SpiralStrings.common_call_length_separator) " · " else "Outgoing call" }
        fun line(outcome: SpiralCall.Outcome): String? {
            val call = SpiralCall(outcome, SpiralCall.Kind.Voice, Outgoing, isMissed = false, ringsUntilMillis = null)
            return SpiralCallWords.spokenRowLine(call, Locale.ENGLISH, words)
        }
        assertThat(line(SpiralCall.Outcome.Answered(299))).isEqualTo("Outgoing call, 4 minutes")
        assertThat(line(SpiralCall.Outcome.Cancelled)).isNull()
    }

    @Test
    fun `a ring says who started the call, but in the Calls tab, whose row has the name already`() {
        val call = SpiralCall(SpiralCall.Outcome.Ringing, SpiralCall.Kind.Voice, Incoming, isMissed = false, ringsUntilMillis = 5)
        val words = SpiralPlainText.Words { id, args ->
            when (id) {
                SpiralStrings.screen_native_call_tile_incoming -> "incoming"
                CommonStrings.common_user_started_a_call -> "${args.single()} started"
                else -> "another"
            }
        }
        assertThat(SpiralCallWords.rowLine(call, callerName = "Olena", Locale.ENGLISH, words)).isEqualTo("Olena started")
        assertThat(SpiralCallWords.historyLine(call, callerName = "Olena", Locale.ENGLISH, words)).isEqualTo("incoming")
        assertThat(SpiralCallWords.icon(call)).isEqualTo(Icon.Running)
        assertThat(SpiralCallWords.tone(call)).isEqualTo(Tone.Success)
    }

    @Test
    fun `a length in the Calls tab breaks before it, never in it nor before its dot`() {
        val call = SpiralCall(SpiralCall.Outcome.Answered(3907), SpiralCall.Kind.Voice, Outgoing, isMissed = false, ringsUntilMillis = null)
        fun wordsWith(separator: String) =
            SpiralPlainText.Words { id, _ -> if (id == SpiralStrings.common_call_length_separator) separator else "Outgoing call" }
        fun history(separator: String) = SpiralCallWords.historyLine(call, callerName = "Olena", Locale.ENGLISH, wordsWith(separator))
        assertThat(history(" · ")).isEqualTo("Outgoing call\u00A0·\u00A01h\u00A05m")
        // Arabic's comma stands at its word already
        assertThat(history("، ")).isEqualTo("Outgoing call، 1h\u00A05m")
        assertThat(SpiralCallWords.rowLine(call, callerName = "Olena", Locale.ENGLISH, wordsWith(" · "))).isEqualTo("Outgoing call · 1h\u00A05m")
    }

    @Test
    fun `only an answered call and a group call have a length`() {
        fun lengthOf(outcome: SpiralCall.Outcome) =
            SpiralCallWords.length(SpiralCall(outcome, SpiralCall.Kind.Voice, Incoming, isMissed = false, ringsUntilMillis = null))
        assertThat(lengthOf(SpiralCall.Outcome.Answered(89))).isEqualTo(89.seconds)
        assertThat(lengthOf(SpiralCall.Outcome.Answered(null))).isNull()
        assertThat(lengthOf(SpiralCall.Outcome.Group(725, isOwnJoined = false))).isEqualTo(725.seconds)
        assertThat(lengthOf(SpiralCall.Outcome.Group(null, isOwnJoined = true))).isNull()
        listOf(
            SpiralCall.Outcome.Ringing,
            SpiralCall.Outcome.Missed,
            SpiralCall.Outcome.Cancelled,
            SpiralCall.Outcome.Ended,
            SpiralCall.Outcome.Declined(true),
        ).forEach {
            assertThat(lengthOf(it)).isNull()
        }
    }

    // W3 § 9's lengths, with ICU's narrow units in English
    @Test
    fun `zero units are dropped, fractions cut, hours never roll into days`() {
        val cases = mapOf(
            2.minutes + 20.seconds + 900.milliseconds to "2m 20s",
            1.minutes to "1m",
            29.seconds to "29s",
            1.hours + 5.seconds to "1h 5s",
            25.hours + 1.minutes + 1.seconds to "25h 1m 1s",
            0.seconds to "0s",
            400.milliseconds to "0s",
        )
        cases.forEach { (length, text) -> assertThat(SpiralCallWords.lengthText(length, Locale.US)).isEqualTo(text) }
    }

    // Operator, 2026-12-20: English keeps its narrow units, as iOS; every other language its short ones, which no letter stands alone in
    @Test
    fun `English reads in narrow units, every other language in short ones`() {
        val length = 1.minutes + 29.seconds
        val cases = mapOf(
            Locale.US to "1m 29s",
            Locale.UK to "1m 29s",
            Locale.forLanguageTag("uk") to "1 хв і 29 с",
            Locale.forLanguageTag("cs") to "1 min, 29 s",
        )
        cases.forEach { (locale, text) -> assertWithMessage("$locale").that(SpiralCallWords.lengthText(length, locale)).isEqualTo(text) }
        assertThat(SpiralCallWords.lengthText(1.hours + 5.seconds, Locale.forLanguageTag("uk"))).isEqualTo("1 год і 5 с")
    }
}
