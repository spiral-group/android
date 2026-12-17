/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.people

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiralrules.flag
import io.element.android.libraries.spiralrules.rows
import io.element.android.libraries.spiralrules.text
import io.element.android.libraries.spiralrules.vectors
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test

class PeopleSearchTest {
    @get:Rule val expect: Expect = Expect.create()

    private val search = PeopleSearch("spiral.md")

    /** W10 § 9.2. */
    @Test
    fun `people only and bare handles`() {
        val cases = vectors("people_search.json").jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(15)
        for (case in cases) {
            val id = case["id"].text
            if (id != null) {
                expect.withMessage(id).that(search.isServiceAccount(id)).isEqualTo(case["service"].flag)
            } else {
                val expected = case["resolves"].text.takeUnless { it == "not a bare handle" }
                expect.withMessage("$case").that(search.resolveBareHandle(case["query"].text!!)).isEqualTo(expected)
            }
        }
    }

    /** W12 § 13. */
    @Test
    fun `bridge users`() {
        val cases = vectors("feed.json").jsonObject.getValue("bridgeUsers").rows
        assertThat(cases).hasSize(8)
        for ((id, isBridge) in cases) {
            expect.withMessage("$id").that(SpiralBridgeUsers.isBridgeUser(id.text!!)).isEqualTo(isBridge.flag)
        }
    }

    @Test
    fun `what isn't an MXID is nobody's account`() {
        assertThat(search.isServiceAccount("spiral")).isFalse()
        assertThat(search.isServiceAccount("@spiral")).isFalse()
        assertThat(search.isServiceAccount("")).isFalse()
    }

    @Test
    fun `a handle has the grammar and the length of an MXID`() {
        assertThat(search.resolveBareHandle("@a/b+c=d")).isEqualTo("@a/b+c=d:spiral.md")
        assertThat(search.resolveBareHandle("@кирилиця")).isNull()
        assertThat(search.resolveBareHandle("alice")).isNull()
        assertThat(search.resolveBareHandle("@" + "a".repeat(244))).isEqualTo("@" + "a".repeat(244) + ":spiral.md")
        assertThat(search.resolveBareHandle("@" + "a".repeat(245))).isNull()
    }

    @Test
    fun `an agent's kind comes from its localpart`() {
        assertThat(SpiralAgentId.kind("@assistant-ann:spiral.md")).isEqualTo(SpiralAgentId.Kind.Assistant)
        assertThat(SpiralAgentId.kind("@agent-acme-1:elsewhere.org")).isEqualTo(SpiralAgentId.Kind.Agent)
        assertThat(SpiralAgentId.kind("@agents:spiral.md")).isNull()
        assertThat(SpiralAgentId.kind("assistant-ann:spiral.md")).isNull()
    }
}
