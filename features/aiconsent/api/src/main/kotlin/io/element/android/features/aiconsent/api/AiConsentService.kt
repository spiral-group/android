/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.aiconsent.api

import kotlinx.coroutines.flow.StateFlow

/**
 * The person's consent to their data reaching third-party AI, as the platform applies it (W10 § 3.3, iOS Brief 0078). The text and its
 * version are the platform's; nothing here decides that a person consented.
 */
interface AiConsentService {
    /**
     * Whether the first run has to ask. [AiConsentRequirement.Unknown] until the session's one read answered. Says nothing about
     * whether the person consented: [AiConsentRequirement.NothingToAsk] also follows a refusal and a failed read.
     */
    val requirement: StateFlow<AiConsentRequirement>

    /**
     * What the platform said last, read or written; `null` until it said anything. Never a guess. Whatever shows or
     * switches «AI allowed» reads `value?.granted == true`, never [requirement].
     */
    val value: StateFlow<AiConsent?>

    /**
     * Records the person's decision for the disclosure in force. A failed «Not now» still ends the question for this run, as nothing
     * reaches AI without a grant; a failed «Allow» leaves it asked.
     */
    suspend fun set(granted: Boolean): Result<Unit>

    /** Reads the platform's answer again, for a page that shows it (W10 § 8.3); [value] follows a read that succeeds. */
    suspend fun refresh(): AiConsentRead
}

sealed interface AiConsentRead {
    data class Known(val consent: AiConsent) : AiConsentRead

    /** This account's server has no platform: nothing is asked or shown. */
    data object NoPlatform : AiConsentRead

    /** Not known: the read failed. */
    data object Failed : AiConsentRead
}

enum class AiConsentRequirement {
    Unknown,
    Required,

    /**
     * Nothing to ask in this run: decided for the version in force (a grant or a refusal), a «Not now» this run, or a failed read.
     * Not a consent: without a grant the server keeps everything from AI.
     */
    NothingToAsk,
}

/** The platform's answer: [granted] is true only for a grant of [currentVersion]. */
data class AiConsent(
    val granted: Boolean,
    val currentVersion: String,
    val decidedVersion: String?,
) {
    /** The person hasn't answered the disclosure in force (iOS `AgentPlatformServiceProtocol.swift:1241`). */
    val needsDecision: Boolean get() = !granted && decidedVersion != currentVersion
}
