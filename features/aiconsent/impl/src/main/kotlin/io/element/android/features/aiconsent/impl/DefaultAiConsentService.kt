/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.aiconsent.impl

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.aiconsent.api.AiConsent
import io.element.android.features.aiconsent.api.AiConsentRead
import io.element.android.features.aiconsent.api.AiConsentRequirement
import io.element.android.features.aiconsent.api.AiConsentService
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.AiConsentRequest
import io.element.android.libraries.agentplatform.api.model.AiConsentResponse
import io.element.android.libraries.agentplatform.api.retryOnceWhenRateLimited
import io.element.android.libraries.agentplatform.api.toResult
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Reads the consent once, when the session starts. A failed read asks nothing and says nothing about the consent: [value] stays `null`.
 * A write's answer is newer than a read that left before it came (W4 § 5.3 rule 2), so such a read is dropped.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultAiConsentService(
    private val client: AgentPlatformClient,
    @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
) : AiConsentService {
    private val lock = Any()

    /** Counts the answers of writes: a read that sees it moved while it was away is older than what is held. */
    private var writes = 0L

    private val mutableRequirement = MutableStateFlow(AiConsentRequirement.Unknown)
    private val mutableValue = MutableStateFlow<AiConsent?>(null)

    override val requirement: StateFlow<AiConsentRequirement> = mutableRequirement.asStateFlow()
    override val value: StateFlow<AiConsent?> = mutableValue.asStateFlow()

    init {
        sessionCoroutineScope.launch { read() }
    }

    override suspend fun refresh(): AiConsentRead = read()

    private suspend fun read(): AiConsentRead {
        val writesBefore = synchronized(lock) { writes }
        val answer = retryOnceWhenRateLimited { client.me.getAiConsent() }
        synchronized(lock) {
            // A write answered while the read was away: what it answered is newer
            if (writes != writesBefore) return mutableValue.value?.let(AiConsentRead::Known) ?: AiConsentRead.Failed
            return when (answer) {
                is AgentPlatformResult.Success -> {
                    val consent = answer.value.toConsent()
                    hold(consent)
                    AiConsentRead.Known(consent)
                }
                is AgentPlatformResult.Failure -> {
                    Timber.tag(TAG).w("Could not read the AI consent: ${answer.error.message}")
                    // Only the first read decides that there is nothing to ask: a later one that fails leaves a question asked
                    if (mutableRequirement.value == AiConsentRequirement.Unknown) mutableRequirement.value = AiConsentRequirement.NothingToAsk
                    if (answer.error is AgentPlatformError.NoPlatform) AiConsentRead.NoPlatform else AiConsentRead.Failed
                }
            }
        }
    }

    override suspend fun set(granted: Boolean): Result<Unit> {
        val answer = client.me.putAiConsent(AiConsentRequest(granted = granted))
        synchronized(lock) {
            when (answer) {
                is AgentPlatformResult.Success -> {
                    writes++
                    hold(answer.value.toConsent())
                }
                is AgentPlatformResult.Failure -> {
                    Timber.tag(TAG).w("Could not record the AI consent decision (granted: $granted): ${answer.error.message}")
                    // Nothing reaches AI without a grant: an unsaved «Not now» only means the question comes back next time
                    if (!granted) mutableRequirement.value = AiConsentRequirement.NothingToAsk
                }
            }
        }
        return answer.toResult().map { }
    }

    /** Under [lock]. */
    private fun hold(consent: AiConsent) {
        mutableValue.value = consent
        mutableRequirement.value = if (consent.needsDecision) AiConsentRequirement.Required else AiConsentRequirement.NothingToAsk
    }

    private companion object {
        const val TAG = "AiConsent"
    }
}

internal fun AiConsentResponse.toConsent() = AiConsent(
    granted = granted,
    currentVersion = currentVersion,
    decidedVersion = decidedVersion,
)
