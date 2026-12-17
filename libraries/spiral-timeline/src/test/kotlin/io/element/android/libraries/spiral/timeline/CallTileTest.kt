/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class CallTileTest {
    @get:Rule val expect: Expect = Expect.create()

    @Test
    fun `the calls of W3`() {
        for (vector in objectVectors("call_tiles", count = 28)) {
            val name = vector.textOrNull("n")
            when (val tile = CallTile.resolve(facts(vector), isDm = vector.flag("dm"), me = "me")) {
                is CallTile.Running -> {
                    expect.withMessage(name).that(vector.flag("running")).isTrue()
                    expect.withMessage(name).that(tile.members).isEqualTo(vector.texts("active"))
                    expect.withMessage(name).that(tile.isJoined).isEqualTo(vector.flag("joined"))
                    expect.withMessage(name).that(tile.startedTs).isEqualTo(vector.seconds("start"))
                }
                is CallTile.Ended -> expectEnded(name, tile, vector)
            }
        }
    }

    private fun expectEnded(name: String?, tile: CallTile.Ended, vector: JsonObject) {
        val outcome = tile.outcome
        val length = when (outcome) {
            is CallOutcome.Answered -> outcome.length
            is CallOutcome.Group -> outcome.length
            else -> null
        }
        expect.withMessage(name).that(outcome.inWords()).isEqualTo(vector.textOrNull("out"))
        expect.withMessage(name).that(length?.inWholeSeconds).isEqualTo(vector.longOrNull("len"))
        expect.withMessage(name).that((outcome as? CallOutcome.Declined)?.isByMe ?: false).isEqualTo(vector.flag("byMe"))
        expect.withMessage(name).that((outcome as? CallOutcome.Group)?.didIJoin ?: false).isEqualTo(vector.flag("iJoined"))
        expect.withMessage(name).that(tile.isOutgoing).isEqualTo(vector.textOrNull("from") == "me")
        vector.textOrNull("title")?.let { expect.withMessage(name).that(tile.title.name.lowercase()).isEqualTo(it) }
        val subtitle = listOfNotNull(length?.inWords(), "<not_joined>".takeIf { outcome is CallOutcome.Group && !outcome.didIJoin }).joinToString(" · ")
        expect.withMessage(name).that(subtitle).isEqualTo(vector.textOrNull("sub").orEmpty())
    }

    @Test
    fun `what each ended tile shows`() {
        fun tile(outcome: CallOutcome, isOutgoing: Boolean = false, isInDm: Boolean = true) =
            CallTile.Ended(outcome, isOutgoing, isInDm).let { Triple(it.title, it.icon, it.canCallBack) }
        val declined = CallOutcome.Declined(isByMe = false)
        val declinedByMe = CallOutcome.Declined(isByMe = true)
        assertThat(tile(declined)).isEqualTo(Triple(CallTile.Title.Declined, CallTile.Icon.Declined, false))
        assertThat(tile(declinedByMe)).isEqualTo(Triple(CallTile.Title.DeclinedByMe, CallTile.Icon.Declined, false))
        assertThat(tile(declined, isInDm = false)).isEqualTo(Triple(CallTile.Title.Ended, CallTile.Icon.Plain, false))
        assertThat(tile(declinedByMe, isInDm = false)).isEqualTo(Triple(CallTile.Title.Ended, CallTile.Icon.Declined, false))
        assertThat(tile(CallOutcome.Missed)).isEqualTo(Triple(CallTile.Title.Missed, CallTile.Icon.Missed, true))
        assertThat(tile(CallOutcome.Cancelled, isOutgoing = true)).isEqualTo(Triple(CallTile.Title.Cancelled, CallTile.Icon.Outgoing, false))
        assertThat(tile(CallOutcome.Answered(null), isOutgoing = true)).isEqualTo(Triple(CallTile.Title.Outgoing, CallTile.Icon.Outgoing, false))
        assertThat(tile(CallOutcome.Answered(null))).isEqualTo(Triple(CallTile.Title.Incoming, CallTile.Icon.Plain, false))
        assertThat(tile(CallOutcome.Group(null, didIJoin = true), isInDm = false)).isEqualTo(Triple(CallTile.Title.Group, CallTile.Icon.Plain, false))
        assertThat(tile(CallOutcome.Unclassified)).isEqualTo(Triple(CallTile.Title.Ended, CallTile.Icon.Plain, false))
    }

    @Test
    fun `an idle assistant makes a call no group`() {
        val facts = facts(members = listOf("me", "peer"))
        assertThat((CallTile.resolve(facts, isDm = true, me = "me") as CallTile.Running).isGroup).isFalse()
        assertThat((CallTile.resolve(facts, isDm = false, me = "me") as CallTile.Running).isGroup).isTrue()
        val three = facts(members = listOf("me", "peer", "third"))
        assertThat((CallTile.resolve(three, isDm = true, me = "me") as CallTile.Running).isGroup).isTrue()
    }

    @Test
    fun `the caller alone`() {
        fun isCallerAlone(vararg members: String) = (CallTile.resolve(facts(members.toList()), isDm = true, me = "me") as CallTile.Running).isCallerAlone
        assertThat(isCallerAlone("peer")).isTrue()
        assertThat(isCallerAlone("me")).isFalse()
        assertThat(isCallerAlone("me", "peer")).isFalse()
    }

    @Test
    fun `how long it was`() {
        assertThat(140.seconds.inWords()).isEqualTo("2m 20s")
        assertThat(1.minutes.inWords()).isEqualTo("1m")
        assertThat((1.hours + 5.seconds).inWords()).isEqualTo("1h 5s")
        assertThat((25.hours + 1.minutes + 1.seconds).inWords()).isEqualTo("25h 1m 1s")
        assertThat(2.hours.inWords()).isEqualTo("2h")
        assertThat(29_999.milliseconds.inWords()).isEqualTo("29s")
        assertThat(999.milliseconds.inWords()).isEqualTo("0s")
        assertThat(Duration.ZERO.inWords()).isEqualTo("0s")
    }

    @Test
    fun `a call that ended before it was answered has no length`() {
        val facts = facts(members = emptyList()).copy(answeredBy = listOf("me"), answeredTs = 5_000, endedTs = 4_000)
        assertThat((CallTile.resolve(facts, isDm = true, me = "me") as CallTile.Ended).outcome).isEqualTo(CallOutcome.Answered(Duration.ZERO))
    }

    private fun Duration.inWords(): String {
        val length = CallLength.of(this)
        return listOfNotNull(length.hours?.let { "${it}h" }, length.minutes?.let { "${it}m" }, length.seconds?.let { "${it}s" }).joinToString(" ")
    }

    private fun CallOutcome.inWords() = when (this) {
        is CallOutcome.Declined -> "declined"
        CallOutcome.Missed -> "missed"
        CallOutcome.Cancelled -> "cancelled"
        is CallOutcome.Answered -> "answered"
        is CallOutcome.Group -> "group"
        CallOutcome.Unclassified -> "unclassified"
    }

    private fun JsonObject.seconds(key: String): Long? = longOrNull(key)?.let { it * 1000 }

    private fun facts(vector: JsonObject) = CallFacts(
        sender = checkNotNull(vector.textOrNull("from")),
        notificationType = if (vector.flag("ring")) "ring" else "notification",
        isVoice = false,
        declinedBy = vector.texts("declinedBy"),
        activeMembers = vector.texts("active"),
        isJoined = vector.flag("joined"),
        answeredBy = vector.texts("answeredBy"),
        answeredTs = vector.seconds("answered"),
        firstJoinedTs = vector.seconds("first"),
        ownJoined = vector.flag("own"),
        endedTs = vector.seconds("end"),
    )

    private fun facts(members: List<String>) = CallFacts(
        sender = "peer",
        notificationType = "ring",
        isVoice = true,
        declinedBy = emptyList(),
        activeMembers = members,
        isJoined = false,
        answeredBy = emptyList(),
        answeredTs = null,
        firstJoinedTs = null,
        ownJoined = false,
        endedTs = null,
    )
}
