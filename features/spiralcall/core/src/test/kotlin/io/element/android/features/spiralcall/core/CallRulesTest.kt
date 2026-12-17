/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.JsonNull
import org.junit.Test

/**
 * W7 § 14's `userID`, `isAgent`, `scope`, `freshCall`, `ringRemaining`, `ringTitle` and `tile`, row by row, and `agentHints`, the joined
 * agents the room's member hint names (iOS `NativeCallConfigurationTests`; docs/DESIGNS/assistants-functional-members.md § 5).
 */
class CallRulesTest {
    private val w7 = vectors("call-vectors.json")
    private val ownUserId = userId(ME)

    @Test
    fun `every block of W7's vectors is run`() {
        // CallRulesTest, CallDerivationTest and CallMediaTest read these; a new block needs its test.
        val run = setOf(
            "userID",
            "isAgent",
            "scope",
            "freshCall",
            "agentHints",
            "ringRemaining",
            "ringTitle",
            "tile",
            "derive",
            "departed",
            "trackExcluded",
            "agentDocument",
            "signalBars",
            "groupFocus",
            "videoQuality",
            "startsOnSpeaker",
            "deviceGone",
        )
        assertWithMessage("blocks").that(w7.keys).containsExactlyElementsIn(run)
    }

    @Test
    fun `userId cuts an identity at its second colon`() {
        val rows = w7.getValue("userID").pairs
        assertWithMessage("rows").that(rows).hasSize(4)
        for (row in rows) {
            val identity = checkNotNull(row[0].text)
            assertWithMessage(identity).that(userId(identity)).isEqualTo(row[1].text)
        }
    }

    @Test
    fun `an agent is one of my own server's`() {
        val rows = w7.getValue("isAgent").rows
        assertWithMessage("rows").that(rows).hasSize(4)
        for (row in rows) {
            val user = checkNotNull(row["user"].text)
            assertWithMessage(user).that(isAgent(user, checkNotNull(row["own"].text))).isEqualTo(row["out"].flag)
        }
    }

    @Test
    fun `scope follows the room and who else joined`() {
        val rows = w7.getValue("scope").rows
        assertWithMessage("rows").that(rows).hasSize(8)
        for ((i, row) in rows.withIndex()) {
            val scope = callScope(
                isDm = row["isDM"].flag!!,
                joinedMembers = row["joined"].whole!!.toInt(),
                activeServiceMembers = row["service"].whole!!.toInt(),
                otherMemberIds = row["others"].texts,
                ownUserId = ownUserId,
            )
            assertWithMessage("scope row $i $row").that(scope.name).isEqualTo(constant(row["out"].text!!))
        }
    }

    @Test
    fun `a fresh call rings a DM and a small private room only`() {
        val rows = w7.getValue("freshCall").rows
        assertWithMessage("rows").that(rows).hasSize(6)
        for ((i, row) in rows.withIndex()) {
            val sends = freshCall(
                isDm = row["isDM"].flag!!,
                isSpace = row["isSpace"].flag!!,
                isPrivate = row["isPrivate"].flag,
                members = row["members"].whole!!.toInt(),
            )
            assertWithMessage("freshCall row $i $row").that(sends.name).isEqualTo(constant(row["out"].text!!))
        }
    }

    @Test
    fun `the ring limit and the scope leave out the joined agents the room's hint names, and only those`() {
        val rows = w7.getValue("agentHints").rows
        assertWithMessage("rows").that(rows).hasSize(10)
        for ((i, row) in rows.withIndex()) {
            val joined = row["joined"].takeUnless { it is JsonNull }?.texts
            val hints = activeAgentHints(
                isDm = row["isDM"].flag!!,
                serviceMembers = row["hint"].texts,
                activeServiceMembersCount = row["active"].whole!!.toInt(),
                joinedMemberIds = joined,
                ownUserId = ownUserId,
            )
            assertWithMessage("agentHints row $i $row").that(hints.toLong()).isEqualTo(row["out"].whole)
        }
    }

    @Test
    fun `the ring's time comes from two server timestamps, capped`() {
        val rows = w7.getValue("ringRemaining").rows
        assertWithMessage("rows").that(rows).hasSize(3)
        for (row in rows) {
            val remaining = ringRemainingMs(row["eventTs"].whole!!, row["expirationTs"].whole!!)
            when (val seconds = row["outSeconds"].whole) {
                null -> {
                    assertWithMessage("$row").that(row["out"].text).isEqualTo("missed")
                    assertWithMessage("$row").that(remaining).isAtMost(0L)
                }
                else -> assertWithMessage("$row").that(remaining).isEqualTo(seconds * 1000)
            }
        }
    }

    @Test
    fun `the ring is called after the person, and the group for a group`() {
        val rows = w7.getValue("ringTitle").rows
        assertWithMessage("rows").that(rows).hasSize(4)
        for (row in rows) {
            val title = ringTitle(isDm = row["isDM"].flag!!, roomName = row["room"].text, callerName = row["caller"].text!!)
            assertWithMessage("$row").that(title).isEqualTo(row["out"].text)
        }
    }

    @Test
    fun `a call's tile reads its outcome`() {
        val rows = w7.getValue("tile").rows
        assertWithMessage("rows").that(rows).hasSize(9)
        for ((i, row) in rows.withIndex()) {
            val tile = callTile(
                isDm = row["isDM"].flag!!,
                isOutgoing = row["mine"].flag!!,
                isRing = row["ring"].flag ?: false,
                activeMembers = row["active"].whole!!.toInt(),
                declinedBy = row["declinedBy"].texts,
                outcome = CallOutcome(
                    answeredBy = row["answeredBy"].texts,
                    answeredTs = row["answeredTs"].whole,
                    firstJoinedTs = row["firstJoinedTs"].whole,
                    endedTs = row["endedTs"].whole,
                    ownUserJoined = row["ownJoined"].flag ?: false,
                ),
                ownUserId = ownUserId,
            )
            val seconds = row["seconds"].whole
            val expected = when (val out = row["out"].text) {
                "missed" -> CallTile.Missed
                "cancelled" -> CallTile.Cancelled
                "ended" -> CallTile.Ended
                "active" -> CallTile.Active
                "declinedByMe" -> CallTile.Declined(byMe = true)
                "declined" -> CallTile.Declined(byMe = false)
                "answered" -> CallTile.Answered(seconds?.times(1000))
                "group" -> CallTile.Group(seconds?.times(1000), ownUserJoined = !row["notJoined"].flag!!)
                else -> error("unknown tile $out")
            }
            assertWithMessage("tile row $i $row").that(tile).isEqualTo(expected)
        }
    }
}
