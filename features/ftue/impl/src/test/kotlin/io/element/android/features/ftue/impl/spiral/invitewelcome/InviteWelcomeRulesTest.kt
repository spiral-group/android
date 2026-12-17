/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral.invitewelcome

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** W10 § 3.7's five rows (iOS `InviteWelcomeOffer.run`), and the name. */
class InviteWelcomeRulesTest {
    private val me = "@nina:spiral.md"
    private val emma = "@emma:spiral.md"

    @Test
    fun `the five rows`() {
        data class Row(val name: String, val settled: Boolean, val shown: Boolean, val answer: InvitedByAnswer?, val expected: InviteWelcomeDecision)
        listOf(
            Row("settled: nothing, whatever is asked", true, true, null, InviteWelcomeDecision.Nothing),
            Row("shown, not recorded: only the write again", false, true, null, InviteWelcomeDecision.RecordOnly),
            Row("the read failed: asked next start", false, false, InvitedByAnswer.Failed, InviteWelcomeDecision.AskNextStart),
            Row("nothing owed: settled", false, false, InvitedByAnswer.Known(welcomeOwed = false, inviterUserId = emma), InviteWelcomeDecision.Settle),
            Row("owed, by a campaign without an inviter: settled", false, false, InvitedByAnswer.Known(true, null), InviteWelcomeDecision.Settle),
            Row("owed, the inviter is me: settled", false, false, InvitedByAnswer.Known(true, me), InviteWelcomeDecision.Settle),
            Row("owed: offered", false, false, InvitedByAnswer.Known(true, emma), InviteWelcomeDecision.Offer(emma)),
        ).forEach { row ->
            assertWithMessage(row.name).that(InviteWelcomeRules.decide(row.settled, row.shown, row.answer, me)).isEqualTo(row.expected)
        }
    }

    @Test
    fun `the platform is asked only before anything was shown or settled`() {
        assertThat(InviteWelcomeRules.needsAnswer(hasSettled = false, hasShown = false)).isTrue()
        assertThat(InviteWelcomeRules.needsAnswer(hasSettled = false, hasShown = true)).isFalse()
        assertThat(InviteWelcomeRules.needsAnswer(hasSettled = true, hasShown = false)).isFalse()
    }

    @Test
    fun `the inviter's name, else the localpart, never the whole ID`() {
        assertThat(InviteWelcomeRules.inviterName("Emma", emma)).isEqualTo("Emma")
        assertThat(InviteWelcomeRules.inviterName(null, emma)).isEqualTo("emma")
        assertThat(InviteWelcomeRules.inviterName("  ", emma)).isEqualTo("emma")
    }
}
