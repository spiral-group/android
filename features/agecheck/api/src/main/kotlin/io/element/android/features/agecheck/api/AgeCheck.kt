/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.api

import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeDecision
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeSituation

/**
 * Whether the store takes the person for an adult where a law makes it share their age range (`docs/DESIGNS/age-signal-check.md`). The
 * decision is the SDK's rule's alone; this asks the store, keeps what the rule says to keep, and never logs any of it.
 */
interface AgeCheck {
    /**
     * Asks the store, as far as the rule wants it asked, and waits for its answer, which may take the person through a page of the
     * store's. A closed app shows itself ([AppClosed]): the caller only stops what it was about to do.
     *
     * @param situation where the person is: about to create an account, or to sign in.
     */
    suspend fun check(situation: SpiralAgeSituation): SpiralAgeDecision

    /**
     * «Check again», and «Share», of the closed screen, which follows [AppClosed].
     *
     * @return whether the store gave an answer: without one the app stays as it was, and the person is told so.
     */
    suspend fun checkAgain(): Boolean
}
