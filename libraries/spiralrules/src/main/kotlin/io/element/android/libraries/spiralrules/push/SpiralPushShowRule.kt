/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.push

import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/**
 * What the phone knows, just before a direct push is shown, of the account its secret names (A13 § 4.3). Read fresh for every
 * decision, never kept.
 *
 * @property sessionId the account the secret belongs to, by the push store.
 * @property isSignedIn the account is in the session store: a secret outlives a sign-out until its listener resets it.
 * @property isSigningOut a sign-out is under way for it: its pushes are taken off the platform, a late one is not shown.
 * @property notificationsAllowed the account's switch on this phone and the system's permission.
 * @property isPinOn the app PIN is set: words that say nothing of the content, no buttons (AD37, W1 Q4).
 * @property onScreen what the app shows in front for this account, of what a push can be about; `null` in the background.
 * @property canAskUnlock buttons on a notification can ask for the phone's unlock (Android 12+, AD24).
 * @property pushAge how long ago the push was sent, by the provider's sent time and the phone's clock; `null` when the provider doesn't say.
 */
data class SpiralPushFacts(
    val sessionId: String,
    val isSignedIn: Boolean,
    val isSigningOut: Boolean,
    val notificationsAllowed: Boolean,
    val isPinOn: Boolean,
    val onScreen: SpiralPushRoute?,
    val canAskUnlock: Boolean,
    val pushAge: Duration? = null,
)

/** The rule's answer for one direct push. */
sealed interface SpiralPushDecision {
    /**
     * Post it on its tag.
     * @property sessionId the account it is shown for.
     * @property subject the push, read.
     * @property content its words, channel, category and route.
     * @property nameFrom the feed activity entry its words are named from, `null` for the generic words.
     * @property withActions Approve and Reject may be drawn (who draws them is A19-3's).
     */
    data class Show(
        val sessionId: String,
        val subject: SpiralPushPayload.Subject,
        val content: SpiralPushContent,
        val nameFrom: String?,
        val withActions: Boolean,
    ) : SpiralPushDecision {
        override fun toString(): String = "Show(${subject.kind})"
    }

    /** Ours but unreadable: counted by [keys], nothing shown. */
    data class Count(val keys: List<String>) : SpiralPushDecision

    /** Nothing shown, nothing counted. [reason] names why, for a log; it never holds a value of the push. */
    data class Drop(val reason: Reason) : SpiralPushDecision

    enum class Reason { NotOurs, BadgeOnly, NoSecret, UnknownSecret, SignedOut, SigningOut, NotAllowed, OnScreen, Withdrawn }
}

/**
 * The one rule for showing a direct push (W1 § 1.2, § 5; A13 § 4.3, § 7.5): **it becomes a notification exactly when its secret
 * belongs to an account that is signed in and not signing out, whose notifications are allowed, it is readable, and what it is
 * about isn't on screen for that account.** Its words are generic when the app PIN is on, and then it has no buttons.
 *
 * A kind this build doesn't know is readable: it is shown as "update the app" (W1 § 2, decision 96); not verifying an agent, which no
 * update brings back (operator, 2026-12-22). Every check of a push's
 * inputs is here; callers only gather [SpiralPushFacts] and do what the answer says.
 */
object SpiralPushShowRule {
    /** [facts] are those of the account [SpiralPushPayload.Subject.clientSecret] names; `null` when no account holds that secret. */
    fun decide(payload: SpiralPushPayload?, facts: SpiralPushFacts?): SpiralPushDecision = when (payload) {
        null -> SpiralPushDecision.Drop(SpiralPushDecision.Reason.NotOurs)
        SpiralPushPayload.BadgeOnly -> SpiralPushDecision.Drop(SpiralPushDecision.Reason.BadgeOnly)
        is SpiralPushPayload.Invalid -> SpiralPushDecision.Count(payload.keys)
        is SpiralPushPayload.Subject -> decide(payload, facts)
    }

    private fun decide(subject: SpiralPushPayload.Subject, facts: SpiralPushFacts?): SpiralPushDecision {
        if (subject.kind == WITHDRAWN_KIND) return drop(SpiralPushDecision.Reason.Withdrawn)
        // Android never guesses the account (W1 § 1.2 step 4)
        if (subject.clientSecret == null) return drop(SpiralPushDecision.Reason.NoSecret)
        if (facts == null) return drop(SpiralPushDecision.Reason.UnknownSecret)
        // A row the platform kept after a removal that didn't finish, or a push in flight across a sign-out: never shown
        if (!facts.isSignedIn) return drop(SpiralPushDecision.Reason.SignedOut)
        if (facts.isSigningOut) return drop(SpiralPushDecision.Reason.SigningOut)
        if (!facts.notificationsAllowed) return drop(SpiralPushDecision.Reason.NotAllowed)
        val content = SpiralPushContent.of(subject)
        // The same approval, the notices for a notice, the post for its like, comment or reply (A13 § 7.5)
        if (content.route != null && content.route.key() == facts.onScreen?.key()) return drop(SpiralPushDecision.Reason.OnScreen)
        return SpiralPushDecision.Show(
            sessionId = facts.sessionId,
            subject = subject,
            content = content,
            nameFrom = content.entryId.takeUnless { facts.isPinOn },
            withActions = content.hasActions && facts.canAskUnlock && !facts.isPinOn && !facts.isOlderThanACard(),
        )
    }

    /**
     * The server closes a reply card 24 hours after it was made (W1 § 8): a push older than that gets no buttons, its tap opens the card.
     * A push without a sent time keeps them; a tap on a closed card is told it is closed.
     */
    private fun SpiralPushFacts.isOlderThanACard(): Boolean = pushAge != null && pushAge > ACTIONS_MAX_AGE

    private val ACTIONS_MAX_AGE = 24.hours

    /** Somebody asked to verify an agent: sent by a server from before 2026-12-22, or kept by Firebase since. */
    private const val WITHDRAWN_KIND = "verification"

    /** Ids compared as the app's own: approvals and posts are lowercased there. */
    private fun SpiralPushRoute.key(): SpiralPushRoute = when (this) {
        is SpiralPushRoute.Approval -> SpiralPushRoute.Approval(id.lowercase(Locale.ROOT))
        is SpiralPushRoute.Post -> SpiralPushRoute.Post(id.lowercase(Locale.ROOT))
        SpiralPushRoute.Notices -> this
    }

    private fun drop(reason: SpiralPushDecision.Reason) = SpiralPushDecision.Drop(reason)
}
