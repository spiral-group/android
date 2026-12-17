/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.security

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.preferences.api.store.SpiralSessionDataStores
import io.element.android.libraries.preferences.api.store.SpiralSessionFile
import io.element.android.libraries.spiralrules.account.SignInMethods
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber

/** The last good answer about the account's ways in, kept for the next opening (W10 § 1 rule 4). */
interface SignInMethodsCache {
    suspend fun read(): SignInMethods?

    suspend fun write(methods: SignInMethods)
}

/**
 * The account's ways in (`GET /me/sign-in-methods`, W10 § 8.2): the last good answer is drawn at once, a read corrects it, a partial answer
 * never erases a known value, and a failure changes nothing.
 */
@SingleIn(SessionScope::class)
@Inject
class SignInMethodsStore(
    private val client: AgentPlatformClient,
    private val cache: SignInMethodsCache,
    @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
) {
    private val lock = Any()
    private var hasRead = false
    private val mutableValue = MutableStateFlow(SignInMethods.Unknown)

    /** [SignInMethods.Unknown] until the cache or a read answered. */
    val value: StateFlow<SignInMethods> = mutableValue.asStateFlow()

    init {
        sessionCoroutineScope.launch {
            val cached = runCatchingExceptions { cache.read() }.getOrNull() ?: return@launch
            synchronized(lock) { if (!hasRead) mutableValue.value = cached }
        }
    }

    /** False when the read failed: [value] stays as it was. */
    suspend fun refresh(): Boolean {
        return when (val answer = client.me.getSignInMethods()) {
            is AgentPlatformResult.Success -> {
                val read = SignInMethods(
                    phrase = answer.value.phrase,
                    apple = answer.value.apple,
                    isAppleAvailable = answer.value.appleAvailable,
                    // A server that doesn't say leaves Google unknown, and the known value stays (google-sign-in § 7)
                    google = answer.value.google,
                    isGoogleAvailable = answer.value.googleAvailable == true,
                )
                val methods = synchronized(lock) {
                    hasRead = true
                    read.filledFrom(mutableValue.value).also { mutableValue.value = it }
                }
                runCatchingExceptions { cache.write(methods) }.onFailure { Timber.w(it, "Could not keep the sign-in methods") }
                true
            }
            is AgentPlatformResult.Failure -> {
                Timber.w("Could not read the sign-in methods: ${answer.error.message}")
                false
            }
        }
    }
}

/**
 * One small file per account, `session_<hash>_sign-in-methods`, the process's one store over it ([SpiralSessionDataStores]: a second
 * session graph over the account gets the same one), gone with the account's session; a write after that is dropped, so a signed-out
 * account's answer isn't written back.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DataStoreSignInMethodsCache(
    dataStores: SpiralSessionDataStores,
    matrixClient: MatrixClient,
    @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
) : SignInMethodsCache {
    private val store = dataStores.get(matrixClient.sessionId, SpiralSessionFile.SignInMethods, sessionCoroutineScope)

    override suspend fun read(): SignInMethods? {
        val preferences = store.data.first()
        if (preferences[KNOWN] != true) return null
        return SignInMethods(
            phrase = preferences[PHRASE],
            apple = preferences[APPLE],
            isAppleAvailable = preferences[APPLE_AVAILABLE] == true,
            google = preferences[GOOGLE],
            isGoogleAvailable = preferences[GOOGLE_AVAILABLE] == true,
        )
    }

    override suspend fun write(methods: SignInMethods) {
        store.edit { preferences ->
            preferences[KNOWN] = true
            methods.phrase?.let { preferences[PHRASE] = it } ?: preferences.remove(PHRASE)
            methods.apple?.let { preferences[APPLE] = it } ?: preferences.remove(APPLE)
            preferences[APPLE_AVAILABLE] = methods.isAppleAvailable
            methods.google?.let { preferences[GOOGLE] = it } ?: preferences.remove(GOOGLE)
            preferences[GOOGLE_AVAILABLE] = methods.isGoogleAvailable
        }
    }

    private companion object {
        val KNOWN = booleanPreferencesKey("known")
        val PHRASE = booleanPreferencesKey("phrase")
        val APPLE = booleanPreferencesKey("apple")
        val APPLE_AVAILABLE = booleanPreferencesKey("apple_available")
        val GOOGLE = booleanPreferencesKey("google")
        val GOOGLE_AVAILABLE = booleanPreferencesKey("google_available")
    }
}
