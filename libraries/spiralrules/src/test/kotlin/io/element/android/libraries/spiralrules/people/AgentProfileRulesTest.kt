/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.people

import com.google.common.truth.Expect
import io.element.android.libraries.spiralrules.people.AgentOwnershipState.OwnAssistant
import io.element.android.libraries.spiralrules.people.AgentOwnershipState.OwnOther
import io.element.android.libraries.spiralrules.people.AgentOwnershipState.ReadFailed
import io.element.android.libraries.spiralrules.people.AgentOwnershipState.Reading
import io.element.android.libraries.spiralrules.people.AgentOwnershipState.SomeoneElses
import io.element.android.libraries.spiralrules.people.SpiralAgentId.Kind.Agent
import io.element.android.libraries.spiralrules.people.SpiralAgentId.Kind.Assistant
import org.junit.Rule
import org.junit.Test

/** W10 § 7.4, column by column. */
class AgentProfileRulesTest {
    @get:Rule val expect: Expect = Expect.create()

    private data class Column(
        val ownership: AgentOwnershipState,
        val verify: Boolean,
        val blockWhenNotBlocked: Boolean,
        val leaveAssistant: Boolean,
        val leaveAgent: Boolean,
        val erase: Boolean,
    )

    private val table = listOf(
        Column(OwnAssistant, verify = false, blockWhenNotBlocked = false, leaveAssistant = false, leaveAgent = false, erase = false),
        Column(OwnOther, verify = false, blockWhenNotBlocked = false, leaveAssistant = true, leaveAgent = true, erase = false),
        Column(SomeoneElses, verify = true, blockWhenNotBlocked = true, leaveAssistant = true, leaveAgent = true, erase = true),
        Column(Reading, verify = false, blockWhenNotBlocked = false, leaveAssistant = false, leaveAgent = true, erase = false),
        // AD62: no Leave of an assistant whose owner a failed read left unknown; the operator, 2026-11-26: no Block either.
        Column(ReadFailed, verify = true, blockWhenNotBlocked = false, leaveAssistant = false, leaveAgent = true, erase = false),
    )

    @Test
    fun `every column of the table`() {
        for (column in table) {
            val o = column.ownership
            expect.withMessage("verify $o").that(AgentProfileRules.offersVerify(o)).isEqualTo(column.verify)
            expect.withMessage("block $o").that(AgentProfileRules.offersBlock(o, isBlocked = false)).isEqualTo(column.blockWhenNotBlocked)
            expect.withMessage("unblock $o").that(AgentProfileRules.offersBlock(o, isBlocked = true)).isTrue()
            expect.withMessage("erase $o").that(AgentProfileRules.offersErase(o)).isEqualTo(column.erase)
            if (o != OwnAssistant) {
                // An own agent of the other kind is never an assistant's id: only the card says it is the personal assistant.
                expect.withMessage("leave assistant $o").that(AgentProfileRules.offersLeave(Assistant, o)).isEqualTo(column.leaveAssistant)
                expect.withMessage("remove assistant $o").that(AgentProfileRules.offersRemove(Assistant, o)).isEqualTo(column.leaveAssistant)
            }
            expect.withMessage("leave agent $o").that(AgentProfileRules.offersLeave(Agent, o)).isEqualTo(column.leaveAgent)
        }
    }

    @Test
    fun `the own assistant is never left nor removed, whatever its id says`() {
        for (kind in SpiralAgentId.Kind.entries) {
            expect.that(AgentProfileRules.offersLeave(kind, OwnAssistant)).isFalse()
            expect.that(AgentProfileRules.offersRemove(kind, OwnAssistant)).isFalse()
        }
    }

    @Test
    fun `the role line is the id's`() {
        expect.that(AgentProfileRules.roleLine(Assistant)).isEqualTo(AgentRoleLine.Assistant)
        expect.that(AgentProfileRules.roleLine(Agent)).isEqualTo(AgentRoleLine.Agent)
    }
}
