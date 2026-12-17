/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral.invitewelcome

/** What the platform said of the person's inviter (`GET /me/invited-by`). [Failed]: it couldn't be asked, which says nothing. */
sealed interface InvitedByAnswer {
    data class Known(val welcomeOwed: Boolean, val inviterUserId: String?) : InvitedByAnswer

    data object Failed : InvitedByAnswer
}

/** What a session start does about the welcome (W10 § 3.7's five rows, iOS `InviteWelcomeOffer.run`). */
sealed interface InviteWelcomeDecision {
    /** Settled for the account: nothing more is asked. */
    data object Nothing : InviteWelcomeDecision

    /** Shown, not recorded: only the `…/welcomed` write is tried again; its success settles. */
    data object RecordOnly : InviteWelcomeDecision

    /** The read failed: nothing now, asked again at the next start. */
    data object AskNextStart : InviteWelcomeDecision

    /** Nothing owed, or the inviter is the person: settled without showing anything. */
    data object Settle : InviteWelcomeDecision

    /** Owed: queued, and shown when the app is ready for it. */
    data class Offer(val inviterUserId: String) : InviteWelcomeDecision
}

object InviteWelcomeRules {
    /**
     * `answer`: `null` when it isn't asked: `hasSettled` or `hasShown` decide first.
     */
    fun decide(hasSettled: Boolean, hasShown: Boolean, answer: InvitedByAnswer?, ownUserId: String): InviteWelcomeDecision = when {
        hasSettled -> InviteWelcomeDecision.Nothing
        hasShown -> InviteWelcomeDecision.RecordOnly
        answer == null || answer == InvitedByAnswer.Failed -> InviteWelcomeDecision.AskNextStart
        answer is InvitedByAnswer.Known -> {
            val inviter = answer.inviterUserId
            // A welcome owed by a campaign (no personal link) has nobody to greet
            if (!answer.welcomeOwed || inviter == null || inviter == ownUserId) InviteWelcomeDecision.Settle else InviteWelcomeDecision.Offer(inviter)
        }
        else -> InviteWelcomeDecision.AskNextStart
    }

    /** Whether the platform needs asking: only before anything was settled or shown. */
    fun needsAnswer(hasSettled: Boolean, hasShown: Boolean) = !hasSettled && !hasShown

    /** The name the welcome greets: the display name, else the ID's localpart; never the whole ID (W10 § 3.7). */
    fun inviterName(displayName: String?, userId: String): String =
        displayName?.takeIf { it.isNotBlank() } ?: userId.removePrefix("@").substringBefore(':')
}
