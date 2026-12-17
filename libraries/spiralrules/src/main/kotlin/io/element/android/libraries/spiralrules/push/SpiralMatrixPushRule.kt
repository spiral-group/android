/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.push

/** What the Matrix side made of a pushed event, once it was fetched. */
enum class SpiralMatrixEvent {
    /** Read, and a kind that is shown: a message, an invite, «your move», a call that rings no more. */
    Shown,

    /** A call that rings now: it goes to the call's own notice, not to the shade's lines. */
    Ring,

    /** Read, but a kind that shows nothing: a reaction, a hidden action, another person's move, an unknown message type. */
    NotShown,

    /** Not read: undecryptable, not found, a fetch that failed (W1 § 3, A13 § 9.1). */
    Unreadable,
}

/**
 * Everything [SpiralMatrixPushRule] needs about one pushed Matrix event, read when it is about to be shown.
 *
 * @property isSignedIn the account the push's secret names still has a session here.
 * @property isSigningOut that account has begun to sign out.
 * @property notificationsAllowed the account's switch on this phone (upstream's local check, kept).
 * @property event what the event turned out to be.
 * @property roomOnScreen the app is in front and shows the event's room (and, for a message, its thread) for that account.
 * @property isPinOn the app PIN is set.
 */
data class SpiralMatrixPushFacts(
    val isSignedIn: Boolean,
    val isSigningOut: Boolean,
    val notificationsAllowed: Boolean,
    val event: SpiralMatrixEvent,
    val roomOnScreen: Boolean,
    val isPinOn: Boolean,
)

/** The rule's answer for one pushed Matrix event. */
sealed interface SpiralMatrixPushDecision {
    /** Show it; [generic]: in words that say nothing of the content (upstream's count of new messages, AD37). */
    data class Show(val generic: Boolean) : SpiralMatrixPushDecision

    /** Nothing in the shade. [reason] is for a log and never holds a value of the event. */
    data class Drop(val reason: Reason) : SpiralMatrixPushDecision

    enum class Reason { SignedOut, SigningOut, Unreadable, NotShown, NotAllowed, OnScreen }
}

/**
 * The one rule for a Matrix push (W1 § 3, § 5; A13 § 9): **a pushed Matrix event becomes a notification exactly when its account is
 * signed in and not signing out, the event could be read, it is a kind that is shown, the account's notifications are on, and its room
 * isn't on screen.** With the app PIN on its words are generic. A call that rings now rings also with notifications off and over its
 * own room, as upstream has it (W1 § 3.3), and keeps its caller's name, which is its own notice's to hide.
 *
 * What can't be read shows nothing: no «You have new messages» line for an undecryptable event or a fetch that failed for good.
 * In an encrypted room the server pushes every event, and most that can't be read are hidden actions (iOS § 5.83). The worker still
 * tries again what failed for the network.
 */
object SpiralMatrixPushRule {
    fun decide(facts: SpiralMatrixPushFacts): SpiralMatrixPushDecision {
        // The account first: a push in flight across a sign-out is never shown, whatever it is
        if (!facts.isSignedIn) return drop(SpiralMatrixPushDecision.Reason.SignedOut)
        if (facts.isSigningOut) return drop(SpiralMatrixPushDecision.Reason.SigningOut)
        val isRing = facts.event == SpiralMatrixEvent.Ring
        when (facts.event) {
            SpiralMatrixEvent.Unreadable -> return drop(SpiralMatrixPushDecision.Reason.Unreadable)
            SpiralMatrixEvent.NotShown -> return drop(SpiralMatrixPushDecision.Reason.NotShown)
            SpiralMatrixEvent.Shown, SpiralMatrixEvent.Ring -> Unit
        }
        if (!facts.notificationsAllowed && !isRing) return drop(SpiralMatrixPushDecision.Reason.NotAllowed)
        if (facts.roomOnScreen && !isRing) return drop(SpiralMatrixPushDecision.Reason.OnScreen)
        return SpiralMatrixPushDecision.Show(generic = facts.isPinOn && !isRing)
    }

    private fun drop(reason: SpiralMatrixPushDecision.Reason) = SpiralMatrixPushDecision.Drop(reason)
}
