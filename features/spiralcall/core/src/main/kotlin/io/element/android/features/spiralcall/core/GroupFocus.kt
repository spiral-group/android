/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

/**
 * Who fills a group call's stage (W7 § 4.9, iOS `NativeCallGroupFocus`). The stage follows the conversation, but only
 * a sustained turn moves it: a cough, a "yes", a breath or two people talking over each other leave it where it is.
 * Time comes in as seconds of a monotonic clock the caller reads; the value is immutable, [update] returns the next.
 */
data class GroupFocus(
    /** Who is on the stage now; null before anyone could be. */
    val focused: String? = null,
    private val speakingSince: Map<String, Double> = emptyMap(),
    /** Since when the person on the stage has been quiet; null while they speak. */
    private val focusedQuietSince: Double? = null,
    /** People the stage was taken from while still speaking: their unbroken run can't take it back. */
    private val outspoken: Set<String> = emptySet(),
) {
    /**
     * Folds in who is in the call and who speaks at [time]. [candidates]: who can take the stage, in the call's order;
     * the first takes it when nobody has yet or the staged person left.
     */
    fun update(time: Double, candidates: List<String>, speaking: Set<String>): GroupFocus {
        val since = speakingSince.filter { it.key in speaking && it.key in candidates }.toMutableMap()
        candidates.filter { it in speaking && it !in since }.forEach { since[it] = time }
        val next = copy(speakingSince = since, outspoken = outspoken intersect speaking)
        val staged = next.focused
        if (staged == null || staged !in candidates) {
            return next.stage(next.longestSpeaker(time, heldFor = 0.0) ?: candidates.firstOrNull(), time, speaking)
        }
        val quiet = next.copy(focusedQuietSince = if (staged in speaking) null else next.focusedQuietSince ?: time)
        val quietSince = quiet.focusedQuietSince
        val stagedSince = since[staged]
        return when {
            quietSince != null -> {
                val turn = quiet.longestSpeaker(time, heldFor = SUSTAINED_TURN)
                if (time - quietSince >= QUIET_HOLD && turn != null) quiet.stage(turn, time, speaking) else quiet
            }
            stagedSince != null && time - stagedSince >= FLOOR_HELD_TOO_LONG -> {
                val turn = quiet.longestSpeaker(time, heldFor = INTERRUPTING_TURN)
                if (turn != null) quiet.copy(outspoken = quiet.outspoken + staged).stage(turn, time, speaking) else quiet
            }
            else -> quiet
        }
    }

    /** When an [update] would next change the stage, if nothing else changes; the caller looks again then. */
    fun nextDecision(after: Double): Double? {
        val earliest = speakingSince.filterKeys(::isEligible).values.minOrNull() ?: return null
        val quietSince = focusedQuietSince
        val stagedSince = focused?.let { speakingSince[it] }
        val moment = when {
            quietSince != null -> maxOf(earliest + SUSTAINED_TURN, quietSince + QUIET_HOLD)
            stagedSince != null -> maxOf(earliest + INTERRUPTING_TURN, stagedSince + FLOOR_HELD_TOO_LONG)
            else -> return null
        }
        return moment.takeIf { it > after }
    }

    private fun stage(id: String?, time: Double, speaking: Set<String>) =
        copy(focused = id, focusedQuietSince = if (id != null && id !in speaking) time else null)

    private fun isEligible(id: String) = id != focused && id !in outspoken

    private fun longestSpeaker(time: Double, heldFor: Double): String? = speakingSince
        .filter { isEligible(it.key) && time - it.value >= heldFor }
        .minWithOrNull(compareBy<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
        ?.key

    companion object {
        /** How long someone must speak, without a break, before the stage turns to them. */
        const val SUSTAINED_TURN = 1.0

        /** How long the staged person must be quiet before it can turn: a breath isn't the end of a turn. */
        const val QUIET_HOLD = 0.5

        /** A voice that never stops (a television by an open microphone) loses the stage after this long. */
        const val FLOOR_HELD_TOO_LONG = 8.0

        /** How long somebody must have spoken to take the stage from a voice that held it too long. */
        const val INTERRUPTING_TURN = 1.5
    }
}
