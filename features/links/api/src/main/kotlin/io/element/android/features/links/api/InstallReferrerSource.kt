/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.links.api

/**
 * Google Play's install referrer (AD17, W2 § 11): the invitation a person tapped before they had the app. Only the Play build has one;
 * the F-Droid build has none, and then nothing is read.
 */
interface InstallReferrerSource {
    suspend fun read(): ReferrerResult
}

sealed interface ReferrerResult {
    /**
     * Play's answer.
     *
     * @param referrer as Play gives it; it may hold an invitation's token: never log it.
     * @param clickSeconds when the link was tapped, else when the install began, 0 when Play says neither.
     */
    data class Play(val referrer: String, val clickSeconds: Long) : ReferrerResult {
        override fun toString() = "Play(<redacted>, $clickSeconds)"
    }

    /** Play can't answer on this device, or not this app: there won't be an answer later either. */
    data object NotSupported : ReferrerResult

    /** Play's service is busy or went away: the next launch asks again. */
    data object TransientFailure : ReferrerResult
}

/** Reads the install referrer once per install, on a launch without a session, and opens the invitation it carries. */
interface InstallReferrerAdoption {
    suspend fun adopt()

    /**
     * Whether the start screen may wait for Play's answer (W2, § 11 rule 9): true the first time it is asked on an install, false ever
     * after, also when that first answer never came. Asked only on a launch without a session.
     */
    suspend fun claimFirstLaunchHold(): Boolean
}
