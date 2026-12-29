/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.impl

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.PatchPhoneRequest
import io.element.android.libraries.agentplatform.api.model.PhoneResponse
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupAnswer
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupFailure
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupReason
import io.element.android.libraries.matrix.api.spiral.contacts.SpiralPhoneLookupRules
import io.element.android.libraries.spiralcontacts.api.ContactMatchStore
import io.element.android.libraries.spiralcontacts.api.ContactMatcher
import io.element.android.libraries.spiralcontacts.api.OwnNumber
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumber
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumberState
import io.element.android.libraries.spiralcontacts.api.PhoneLookupClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import timber.log.Timber

/**
 * One request at a time, so that a read that began before a change never answers after it. What a refusal means is Rust's; an answer that
 * is none, a server without the route among them, changes nothing: a server that never knew the feature stays [OwnPhoneNumberState.Unknown].
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultOwnPhoneNumber(
    private val lookupClient: PhoneLookupClient,
    private val platform: AgentPlatformClient,
    private val rules: SpiralPhoneLookupRules,
    private val memory: OwnPhoneNumberMemory,
    private val matrixClient: MatrixClient,
    private val matcher: ContactMatcher,
    private val store: ContactMatchStore,
    @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
) : OwnPhoneNumber {
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow<OwnPhoneNumberState>(OwnPhoneNumberState.Unknown)

    /** Hidden as a server without the feature is, and unlike there nobody found is kept. */
    @Volatile private var isNotForThisAccount = false
    override val state: StateFlow<OwnPhoneNumberState> = mutableState.asStateFlow()

    init {
        sessionCoroutineScope.launch {
            val remembered = runCatchingExceptions { memory.read() }.getOrNull() ?: return@launch
            // Unless a read was faster
            mutableState.compareAndSet(OwnPhoneNumberState.Unknown, remembered)
        }
    }

    override suspend fun refresh(): Boolean = mutex.withLock { read() }.also { emptyIfRefused() }

    /** Whether the account may look up is Rust's to say. What an answer says nothing of stays as it was known. */
    private suspend fun read(): Boolean {
        val answer = lookupClient.status()
        val refusal = rules.refusal(answer)
        val failure = rules.failure(answer)
        val state = when {
            refusal == PhoneLookupFailure.Unavailable || refusal == PhoneLookupFailure.NotForThisAccount -> OwnPhoneNumberState.Unavailable
            failure == null -> decode(answer, mayLookUp = refusal == null)
            refusal != null -> OwnPhoneNumberState.Known(hasNumber = false, mayLookUp = false, number = null)
            else -> null.also { Timber.w("The account's own number could not be read: $failure") }
        } ?: return false
        isNotForThisAccount = refusal == PhoneLookupFailure.NotForThisAccount
        keep(state)
        return true
    }

    override suspend fun setFindable(isFindable: Boolean): Boolean = mutex.withLock {
        when (val answer = platform.me.patchPhone(PatchPhoneRequest(discoverable = isFindable))) {
            is AgentPlatformResult.Success -> {
                // The switch says nothing of looking up
                keep(answer.value.toState(mayLookUp = (mutableState.value as? OwnPhoneNumberState.Known)?.mayLookUp == true))
                true
            }
            is AgentPlatformResult.Failure -> {
                Timber.w("Whether the number finds the account could not be changed: ${answer.error.message}")
                false
            }
        }
    }

    override suspend fun remove(): Boolean = mutex.withLock { delete() }

    /**
     * An account that may not look anybody up, by the number it lacks or by what it is, has nobody «Already on Spiral», nor on the phone's
     * contact cards, and nothing of its phone book kept: a round, which is refused before it sends a number, empties the store by Rust's rule.
     */
    private suspend fun emptyIfRefused() {
        val isRefused = isNotForThisAccount || (mutableState.value as? OwnPhoneNumberState.Known)?.mayLookUp == false
        if (!isRefused || store.stored(matrixClient.sessionId).getOrNull()?.isEmpty == true) return
        runCatchingExceptions { matcher.refresh(PhoneLookupReason.Refreshed) }
            .onFailure { Timber.w("The matches could not be emptied: ${it.javaClass.simpleName}") }
    }

    /**
     * The server's yes is enough: whoever was found by the number goes from the phone with it, and from its contact cards, which follow the
     * store. A round would read the number again first, and leave them all until the next start when that fails.
     */
    private suspend fun delete(): Boolean {
        return when (val answer = platform.me.deletePhone()) {
            is AgentPlatformResult.Success -> withContext(NonCancellable) {
                // First: an app killed in between is left with a number that is gone, which the next start finds out, and not with the matches
                store.clear(matrixClient.sessionId)
                if (mutableState.value is OwnPhoneNumberState.Known) {
                    keep(OwnPhoneNumberState.Known(hasNumber = false, mayLookUp = false, number = null))
                }
                true
            }
            is AgentPlatformResult.Failure -> {
                Timber.w("The number could not be removed: ${answer.error.message}")
                false
            }
        }
    }

    private suspend fun keep(state: OwnPhoneNumberState) {
        mutableState.value = state
        runCatchingExceptions { memory.write(state) }
            .onFailure { Timber.w("What is known of the own number could not be kept: ${it.javaClass.simpleName}") }
    }

    /** Null for a body this build can't read. Its error quotes the body, so it goes no further. */
    private fun decode(answer: PhoneLookupAnswer, mayLookUp: Boolean): OwnPhoneNumberState? {
        val body = (answer as? PhoneLookupAnswer.Http)?.body ?: return null
        return runCatchingExceptions { json.decodeFromString<PhoneResponse>(body).toState(mayLookUp) }
            .onFailure { Timber.w("The account's own number could not be read: ${it.javaClass.simpleName}") }
            .getOrNull()
    }

    private fun PhoneResponse.toState(mayLookUp: Boolean): OwnPhoneNumberState = if (!available) {
        OwnPhoneNumberState.Unavailable
    } else {
        OwnPhoneNumberState.Known(
            hasNumber = phone != null,
            mayLookUp = mayLookUp,
            number = phone?.let {
                OwnNumber(display = it.display, isFindable = it.discoverable, isConfirmedInTelegram = it.verifiedVia == VIA_TELEGRAM)
            },
        )
    }

    private companion object {
        const val VIA_TELEGRAM = "telegram"
        val json = Json { ignoreUnknownKeys = true }
    }
}
