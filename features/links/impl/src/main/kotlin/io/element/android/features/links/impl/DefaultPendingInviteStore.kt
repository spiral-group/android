/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.links.impl

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.links.api.InviteLookupService
import io.element.android.features.links.api.PendingInviteStore
import io.element.android.libraries.core.coroutine.withPreviousValue
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.oauth.api.OAuthRequest
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.libraries.sessionstorage.api.LoggedInState
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.spirallinks.InviteLookup
import io.element.android.libraries.spirallinks.PendingInvite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

private val pendingInviteKey = stringPreferencesKey("pendingInvite")

/**
 * The rules of W2, § 4.1. The lookup writes what it learns only while the invitation it asked about is still the stored one. Another
 * invitation while one is stored, or while a sign-in page is open, is only offered: the person chooses on the start screen (operator,
 * 2026-11-27). An invitation that the server calls dead is taken out of the store, so that it rides on no sign-up, and [dead] says why until
 * another link is opened or somebody signs in (operator, 2026-12-23). Nothing here logs the token or the inviter.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultPendingInviteStore(
    preferenceDataStoreFactory: PreferenceDataStoreFactory,
    private val inviteLookupService: InviteLookupService,
    private val sessionStore: SessionStore,
    private val signInRequest: OAuthRequest,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
) : PendingInviteStore {
    private val store = preferenceDataStoreFactory.create("spiral_pending_invite")
    private val mutex = Mutex()
    private var lookup: Job? = null
    private var offerLookup: Job? = null

    /** Every offer's lookup still on its way, the withdrawn ones too, for [awaitEveryOfferLookup]; each leaves when it ends. */
    private val offerLookups: MutableSet<Job> = ConcurrentHashMap.newKeySet()
    private var offering: String? = null
    private val mutableOffered = MutableStateFlow<PendingInvite?>(null)
    override val offered: StateFlow<PendingInvite?> = mutableOffered.asStateFlow()

    /** The token [dead] tells of: the same link again asks once more and leaves the words standing meanwhile. */
    private var deadToken: String? = null
    private val mutableDead = MutableStateFlow<InviteLookup.Dead?>(null)
    override val dead: StateFlow<InviteLookup.Dead?> = mutableDead.asStateFlow()

    override val pending: Flow<PendingInvite?> = store.data
        .map { preferences -> preferences[pendingInviteKey]?.let(::decode) }
        .distinctUntilChanged()

    init {
        appCoroutineScope.launch {
            // Once per launch: the invitation may have been used up, or its inviter renamed, since it was stored
            val stored = pending.first()
            if (stored != null && sessionStore.getAllSessions().isEmpty()) startLookup(stored.token)
        }
        sessionStore.loggedInStateFlow()
            .withPreviousValue()
            .onEach { (previous, current) ->
                // A session started, the one invited or not, or it ended
                if (current is LoggedInState.LoggedIn || previous is LoggedInState.LoggedIn) clear()
            }
            .launchIn(appCoroutineScope)
    }

    override suspend fun open(token: String): Boolean = mutex.withLock {
        if (sessionStore.getAllSessions().isNotEmpty()) return@withLock false
        val stored = pending.first()
        when {
            // The same link again keeps its inviter, and a page opened with it goes on
            stored?.token == token -> startLookup(token)
            stored == null && deadToken == token && !signInRequest.isInProgress -> askAgain(token)
            stored == null && !signInRequest.isInProgress -> {
                // In this order the invitation takes the words' place, with no moment of neither
                write(PendingInvite(token))
                setDead(null, null)
                startLookup(token)
            }
            mutableOffered.value?.token == token || offering == token && offerLookup?.isActive == true -> Unit
            else -> offer(token)
        }
        true
    }

    override suspend fun acceptOffer() = mutex.withLock {
        val chosen = mutableOffered.value ?: return@withLock
        withdrawOffer()
        write(chosen)
        setDead(null, null)
        startLookup(chosen.token)
    }

    override suspend fun declineOffer() = mutex.withLock {
        withdrawOffer()
    }

    /**
     * Asked only once the server answered, so that the question doesn't change under the finger. A dead invitation isn't asked about: the one
     * that is stored stays, and is what the person can use; with none stored, [dead] tells of it.
     */
    private fun offer(token: String) {
        offerLookup?.cancel()
        offering = token
        val job = appCoroutineScope.launch {
            val answer = inviteLookupService.lookup(token)
            // One that couldn't be checked is asked about without a name; a dead one leaves the question on screen as it is
            val offer = PendingInvite.afterLookup(PendingInvite(token), askedToken = token, lookup = answer)
            // An answer that comes as a session starts, a sign-out, or a newer link withdraws it, is too late
            mutex.withLock {
                if (offering != token || sessionStore.getAllSessions().isNotEmpty()) return@withLock
                if (offer != null) {
                    mutableOffered.value = offer
                } else if (answer is InviteLookup.Dead && pending.first() == null) {
                    setDead(token, answer)
                }
            }
        }
        offerLookups += job
        job.invokeOnCompletion { offerLookups -= job }
        offerLookup = job
    }

    private fun withdrawOffer() {
        offerLookup?.cancel()
        offerLookup = null
        offering = null
        mutableOffered.value = null
    }

    private suspend fun write(invite: PendingInvite) {
        store.edit { preferences -> preferences[pendingInviteKey] = encode(invite) }
    }

    private fun startLookup(token: String) {
        lookup?.cancel()
        lookup = appCoroutineScope.launch {
            val answer = inviteLookupService.lookup(token)
            mutex.withLock {
                // Before the invitation goes: the words are there the moment its place is free
                if (answer is InviteLookup.Dead && pending.first()?.token == token) setDead(token, answer)
                store.edit { preferences ->
                    val stored = preferences[pendingInviteKey]?.let(::decode)
                    val updated = PendingInvite.afterLookup(stored, askedToken = token, lookup = answer)
                    if (updated == null) preferences.remove(pendingInviteKey) else preferences[pendingInviteKey] = encode(updated)
                }
            }
        }
    }

    /** The link of the dead invitation again. It can have become usable: until the server says so, or gives no answer, the words stand. */
    private fun askAgain(token: String) {
        lookup?.cancel()
        lookup = appCoroutineScope.launch {
            val answer = inviteLookupService.lookup(token)
            mutex.withLock {
                when (answer) {
                    is InviteLookup.Dead -> setDead(token, answer)
                    is InviteLookup.Valid -> {
                        val invite = PendingInvite.afterLookup(PendingInvite(token), askedToken = token, lookup = answer) ?: return@withLock
                        if (signInRequest.isInProgress) {
                            // A sign-in was begun meanwhile: only offered, as any link over one
                            mutableOffered.value = invite
                        } else {
                            write(invite)
                            setDead(null, null)
                        }
                    }
                    InviteLookup.Failed -> Unit
                }
            }
        }
    }

    private fun setDead(token: String?, why: InviteLookup.Dead?) {
        deadToken = token
        mutableDead.value = why
    }

    /** For tests: the lookup in flight is over and what it learnt is written. */
    internal suspend fun awaitLookup() {
        lookup?.join()
    }

    /** For tests: the same for the offered invitation. */
    internal suspend fun awaitOfferLookup() {
        offerLookup?.join()
    }

    /** For tests: every offer's lookup is over, a withdrawn one whose answer came late too, and nothing more of it can be written. */
    internal suspend fun awaitEveryOfferLookup() {
        // Copied in one step: toList() asks the size first and fails when the only lookup ends in between
        ArrayList(offerLookups).joinAll()
    }

    private suspend fun clear() {
        mutex.withLock {
            lookup?.cancel()
            lookup = null
            withdrawOffer()
            setDead(null, null)
            store.edit { it.remove(pendingInviteKey) }
        }
    }
}

private const val TOKEN = "token"
private const val NAME = "inviterDisplayName"
private const val USER_ID = "inviterUserId"

internal fun encode(invite: PendingInvite): String = buildJsonObject {
    put(TOKEN, invite.token)
    invite.inviterDisplayName?.let { put(NAME, it) }
    invite.inviterUserId?.let { put(USER_ID, it) }
}.toString()

/** Null for a value this build can't read: it was written by no build of the app, so there is nothing to keep. */
internal fun decode(value: String): PendingInvite? {
    val json = try {
        Json.parseToJsonElement(value) as? JsonObject
    } catch (_: SerializationException) {
        null
    }
    fun string(key: String) = (json?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
    val token = string(TOKEN)
    if (token == null) {
        Timber.w("The stored invitation can't be read")
        return null
    }
    return PendingInvite(token, inviterDisplayName = string(NAME), inviterUserId = string(USER_ID))
}
