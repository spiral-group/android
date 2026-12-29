/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Rule
import org.junit.Test

class InviteTest {
    @get:Rule val expect: Expect = Expect.create()

    /** W2 § 13.5. */
    @Test
    fun `the answers about an invitation`() {
        val cases = vectors("invite_lookup.json").jsonArray
        assertThat(cases).hasSize(7)
        for (case in cases.map { it.jsonObject }) {
            val lookup = InviteLookup.read(case["body"].text!!)
            val stored = PendingInvite("T1234", "Before", "@before:spiral.md")
            val expected = when (val pending = case.getValue("pending")) {
                JsonNull -> null
                is JsonObject -> PendingInvite(pending["token"].text!!, pending["inviterDisplayName"].text, pending["inviterUserId"].text)
                is JsonPrimitive -> stored
                else -> error("Unknown pending $pending")
            }
            expect.withMessage("$case").that(PendingInvite.afterLookup(stored, "T1234", lookup)).isEqualTo(expected)
            expect.withMessage("$case").that(lookup.signedInOutcome().name()).isEqualTo(case["signedIn"].text)
        }
    }

    @Test
    fun `an inviter that can't be read is no answer`() {
        assertThat(InviteLookup.read("""{"state":"valid","inviter":{"display_name":"Ann"}}""")).isEqualTo(InviteLookup.Failed)
        assertThat(InviteLookup.read("""{"state":"valid","inviter":"Ann"}""")).isEqualTo(InviteLookup.Failed)
        assertThat(InviteLookup.read("""{"state":1}""")).isEqualTo(InviteLookup.Failed)
        assertThat(InviteLookup.read("[]")).isEqualTo(InviteLookup.Failed)
        assertThat(InviteLookup.read("""{"state":""" + "[".repeat(60_000) + "]".repeat(60_000) + "}")).isEqualTo(InviteLookup.Failed)
        assertThat(InviteLookup.read("""{"state":"\u12G4"}""")).isEqualTo(InviteLookup.Failed)
        for (mxid in listOf("", "ann", "@ann", "@:spiral.md", "@ann:", "ann:spiral.md", "@ann:spiral.md/x", "@an n:spiral.md", "https://evil.example")) {
            assertThat(InviteLookup.read("""{"state":"valid","inviter":{"display_name":"Ann","mxid":"$mxid"}}""")).isEqualTo(InviteLookup.Failed)
        }
        assertThat(InviteLookup.read("""{"state":"valid","inviter":{"display_name":"Ann","mxid":"@ann:localhost:8448"}}"""))
            .isEqualTo(InviteLookup.Valid(InviteLookup.Inviter("Ann", "@ann:localhost:8448")))
        assertThat(InviteLookup.read("<html>")).isEqualTo(InviteLookup.Failed)
    }

    @Test
    fun `a dead invitation says why`() {
        assertThat(InviteLookup.read("""{"state":"expired"}""")).isEqualTo(InviteLookup.Dead.Expired)
        assertThat(InviteLookup.read("""{"state":"exhausted"}""")).isEqualTo(InviteLookup.Dead.UsedUp)
        assertThat(InviteLookup.read("""{"state":"invalid"}""")).isEqualTo(InviteLookup.Dead.Unknown)
        assertThat(InviteLookup.read("""{"state":"retired"}""")).isEqualTo(InviteLookup.Failed)
    }

    @Test
    fun `an answer for a replaced token is dropped`() {
        val stored = PendingInvite("new1")
        val lookup = InviteLookup.Valid(InviteLookup.Inviter("Ann", "@ann:spiral.md"))
        assertThat(PendingInvite.afterLookup(stored, "old1", lookup)).isEqualTo(stored)
        assertThat(PendingInvite.afterLookup(stored, "old1", InviteLookup.Dead.UsedUp)).isEqualTo(stored)
        assertThat(PendingInvite.afterLookup(null, "old1", lookup)).isNull()
    }

    @Test
    fun `the same link keeps the inviter and another one replaces it`() {
        val stored = PendingInvite("T1234", "Ann", "@ann:spiral.md")
        assertThat(PendingInvite.afterLink(stored, "T1234")).isEqualTo(stored)
        assertThat(PendingInvite.afterLink(stored, "T5678")).isEqualTo(PendingInvite("T5678"))
        assertThat(PendingInvite.afterLink(null, "T5678")).isEqualTo(PendingInvite("T5678"))
    }

    /** W2 § 13.6. */
    @Test
    fun `the invitation of the install referrer`() {
        val cases = vectors("install_referrer.json").jsonArray
        assertThat(cases).hasSize(12)
        for (case in cases.map { it.jsonObject }) {
            val token = InstallReferrerInvite.adopt(
                referrer = case["referrer"].text!!,
                clickSeconds = case.getValue("click").jsonPrimitive.long,
                nowSeconds = 1_764_000_000,
                hasSession = case.getValue("session").jsonPrimitive.boolean,
                stored = case["existing"].text?.let { PendingInvite(it) },
            )
            expect.withMessage("$case").that(token).isEqualTo(case["out"].text)
        }
    }

    @Test
    fun `the first invitation of a referrer counts`() {
        assertThat(InstallReferrerInvite.token("spiral_invite=first&spiral_invite=second")).isEqualTo("first")
        assertThat(InstallReferrerInvite.token("spiral_invite=a%5Fb-C9")).isEqualTo("a_b-C9")
        assertThat(InstallReferrerInvite.token("spiral_invite=abcd%")).isNull()
        assertThat(InstallReferrerInvite.token("xspiral_invite=abcd")).isNull()
        assertThat(InstallReferrerInvite.token("spiral_invite=abcd%0A")).isNull()
    }

    @Test
    fun `a click at an impossible time is stale`() {
        fun adopt(click: Long) = InstallReferrerInvite.adopt("spiral_invite=abcd", click, nowSeconds = 1_764_000_000, hasSession = false, stored = null)
        assertThat(adopt(-1)).isNull()
        assertThat(adopt(Long.MIN_VALUE)).isNull()
        assertThat(adopt(Long.MAX_VALUE)).isEqualTo("abcd")
    }

    private fun SignedInInviteOutcome.name() = when (this) {
        is SignedInInviteOutcome.OpenProfile -> "profile:$userId"
        SignedInInviteOutcome.AlreadyMember -> "invite_link_opened_while_signed_in"
        SignedInInviteOutcome.Failed -> "error_unknown"
    }
}
